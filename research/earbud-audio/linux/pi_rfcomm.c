#include "otd_opus.h"
#include "pi_pcm.h"

#include <bluetooth/bluetooth.h>
#include <errno.h>
#include <fcntl.h>
#include <gio/gio.h>
#include <gio/gunixfdlist.h>
#include <glib-unix.h>
#include <inttypes.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#define PROFILE_PATH "/org/overtooth/Duplex"
#define BLUEZ_NAME "org.bluez"
#define PROFILE_MANAGER "org.bluez.ProfileManager1"

static const char profile_xml[] =
    "<node><interface name='org.bluez.Profile1'>"
    "<method name='Release'/>"
    "<method name='NewConnection'><arg type='o' direction='in'/>"
    "<arg type='h' direction='in'/><arg type='a{sv}' direction='in'/></method>"
    "<method name='RequestDisconnection'><arg type='o' direction='in'/></method>"
    "</interface></node>";

typedef struct {
    GMainLoop *loop;
    GDBusConnection *bus;
    char *owner;
    char *peer;
    char *microphone;
    int channel;
    int complexity;
    gboolean trace;

    int fd;
    guint timer;
    uint64_t opened_us;
    uint64_t last_capture_us;
    uint64_t last_frame_us;
    uint32_t live_stream;
    unsigned submitted, xruns, blocked, session;
    uint8_t write_buffer[OTD_PREFIX + OTD_MAX_CONTROL];
    size_t write_size, written;
    uint64_t age_origin, partial_since;
    unsigned frame_ms;

    otd_uplink uplink;
    otd_opus opus;
    pi_pcm pcm;
} service;

static void close_capture(service *s)
{
    if (s->pcm.device) {
        pi_pcm_close(&s->pcm);
    }
    s->last_capture_us = 0;
}

static void close_session(service *s, const char *reason)
{
    if (s->timer) {
        g_source_remove(s->timer);
        s->timer = 0;
    }
    if (s->fd < 0) {
        return;
    }
    close_capture(s);
    close(s->fd);
    s->fd = -1;
    s->write_size = s->written = 0;
    printf("OTD_CLOSE session=%u reason=%s submit=%u duration_us=%" PRIu64
           " capture_gap=%" PRIu32 " pcm_drop=%" PRIu32 " tx_drop=%" PRIu32
           " expired=%" PRIu32 " encode_err=%" PRIu32 " xrun=%u blocked=%u\n",
           s->session, reason, s->submitted, pi_now_us() - s->opened_us,
           s->uplink.stats.missing_capture, s->uplink.stats.pcm_drops, s->uplink.stats.packet_drops,
           s->uplink.stats.expired_packets, s->uplink.stats.encode_failures, s->xruns, s->blocked);
    otd_close(&s->uplink);
}

static bool receive_commands(service *s)
{
    for (unsigned i = 0; i < 8; ++i) {
        uint8_t input[512];
        ssize_t count = recv(s->fd, input, sizeof(input), MSG_DONTWAIT);
        if (count < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR)) {
            return true;
        }
        if (count <= 0 || !otd_receive(&s->uplink, input, (size_t)count)) {
            return false;
        }
    }
    return true;
}

static bool capture_ready(service *s)
{
    if (!s->uplink.active) {
        close_capture(s);
        return true;
    }
    if (s->live_stream != s->uplink.stream_serial) {
        close_capture(s);
        s->live_stream = s->uplink.stream_serial;
        s->last_frame_us = 0;
        if (!pi_pcm_open(&s->pcm, s->microphone)) {
            return false;
        }
        printf("OTD_CAPTURE session=%u stream=%" PRIu32 " frame_ms=%u\n",
               s->session, s->live_stream, s->uplink.frame_samples / 16u);
    }

    for (unsigned i = 0; i < 4; ++i) {
        uint64_t captured_us = 0;
        int result = pi_pcm_read(&s->pcm, &captured_us);
        if (result == 0) {
            break;
        }
        if (result == -2) {
            return false;
        }
        if (result == -1) {
            ++s->xruns;
            uint64_t elapsed = s->last_capture_us ? pi_now_us() - s->last_capture_us : 10000u;
            unsigned missed = (unsigned)(elapsed > 500000u ? 50u : (elapsed + 5000u) / 10000u);
            for (unsigned gap = 0; gap < (missed ? missed : 1u); ++gap) {
                otd_capture_tick(&s->uplink, NULL);
            }
            s->last_capture_us = 0;
            break;
        }
        s->last_capture_us = captured_us;
        otd_capture_timed(&s->uplink, s->pcm.pcm, captured_us);
        (void)otd_encode_one(&s->uplink);
    }
    return true;
}

static uint16_t sequence(const uint8_t *bytes)
{
    return (uint16_t)((unsigned)bytes[4] | ((unsigned)bytes[5] << 8));
}

static void record_submit(service *s)
{
    if (!s->age_origin) {
        return;
    }
    uint64_t now = pi_now_us();
    uint64_t gap = s->last_frame_us ? now - s->last_frame_us : 0;
    s->last_frame_us = now;
    ++s->submitted;
    if (s->trace) {
        printf("OTD_TX session=%u stream=%" PRIu32 " frame_ms=%u seq=%u age_us=%" PRIu64
               " interval_us=%" PRIu64 " queue=%u\n",
               s->session, s->live_stream, s->frame_ms, (unsigned)sequence(s->write_buffer),
               now >= s->age_origin ? now - s->age_origin : 0,
               gap, s->uplink.tx_count);
    }
    if (s->submitted % 100u == 0) {
        printf("OTD_PROGRESS session=%u submit=%u expired=%" PRIu32 " microphone_peak=%u\n",
               s->session, s->submitted, s->uplink.stats.expired_packets, s->pcm.level);
        s->pcm.level = 0;
    }
}

static bool transmit(service *s)
{
    uint64_t now = pi_now_us();
    otd_expire(&s->uplink, now, s->uplink.frame_samples > 320u ? 60000u : 30000u);
    for (unsigned i = 0; i < 4; ++i) {
        bool continuing = s->write_size != 0;
        if (continuing && now - s->partial_since >= UINT64_C(100000)) {
            return false;
        }
        const uint8_t *wire = s->write_buffer;
        size_t count = continuing ? s->write_size : otd_peek(&s->uplink, &wire);
        if (count == 0) {
            return true;
        }

        ssize_t done = send(s->fd, wire + s->written, count - s->written, MSG_DONTWAIT | MSG_NOSIGNAL);
        if (done < 0 && (errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR)) {
            ++s->blocked;
            return true;
        }
        if (done <= 0) {
            return false;
        }
        if (!continuing) {
            memcpy(s->write_buffer, wire, count);
            s->write_size = count;
            s->age_origin = otd_peek_capture_us(&s->uplink);
            s->frame_ms = s->uplink.frame_samples / 16u;
            s->partial_since = now;
            otd_consume(&s->uplink);
        }
        s->written += (size_t)done;
        if (s->written < s->write_size) {
            return true;
        }
        record_submit(s);
        s->write_size = s->written = 0;
    }
    return true;
}

static gboolean active_tick(gpointer data)
{
    service *s = data;
    const char *failed = NULL;
    if (!receive_commands(s)) {
        failed = "link_or_control";
    } else if (!capture_ready(s)) {
        failed = "capture";
    } else if (!transmit(s)) {
        failed = "send_stalled";
    }
    if (!failed) {
        return G_SOURCE_CONTINUE;
    }
    s->timer = 0;
    close_session(s, failed);
    return G_SOURCE_REMOVE;
}

static bool secure_socket(int fd)
{
    struct bt_security level = {0};
    socklen_t size = sizeof(level);
    int flags = fcntl(fd, F_GETFL);
    return flags >= 0 && fcntl(fd, F_SETFL, flags | O_NONBLOCK) == 0 &&
           getsockopt(fd, SOL_BLUETOOTH, BT_SECURITY, &level, &size) == 0 &&
           level.level >= BT_SECURITY_MEDIUM;
}

static void new_connection(service *s, GVariant *parameters, GDBusMethodInvocation *call)
{
    const char *device;
    gint32 descriptor;
    GVariant *properties;
    g_variant_get(parameters, "(&oh@a{sv})", &device, &descriptor, &properties);
    g_variant_unref(properties);
    if (strcmp(device, s->peer) != 0 || s->fd >= 0) {
        g_dbus_method_invocation_return_dbus_error(call, "org.bluez.Error.Rejected", "Peer or slot not authorized");
        return;
    }
    GUnixFDList *fds = g_dbus_message_get_unix_fd_list(g_dbus_method_invocation_get_message(call));
    int fd = fds ? g_unix_fd_list_get(fds, descriptor, NULL) : -1;
    if (fd < 0 || !secure_socket(fd)) {
        if (fd >= 0) {
            close(fd);
        }
        fprintf(stderr, "OTD_REJECT bluetooth_security\n");
        g_dbus_method_invocation_return_dbus_error(call, "org.bluez.Error.Rejected", "Encrypted RFCOMM required");
        return;
    }
    int bytes = 1024;
    (void)setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &bytes, sizeof(bytes));
    s->fd = fd;
    s->opened_us = pi_now_us();
    ++s->session;
    s->live_stream = s->submitted = s->xruns = s->blocked = 0;
    otd_codec codec = otd_opus_codec(&s->opus);
    otd_open(&s->uplink, &codec, true);
    s->timer = g_timeout_add(2, active_tick, s);
    printf("OTD_OPEN session=%u\n", s->session);
    g_dbus_method_invocation_return_value(call, NULL);
}

static void profile_method(GDBusConnection *bus, const gchar *sender, const gchar *path, const gchar *interface,
                           const gchar *method, GVariant *parameters, GDBusMethodInvocation *call, gpointer data)
{
    (void)bus;
    (void)path;
    (void)interface;
    service *s = data;
    if (!s->owner || strcmp(sender, s->owner) != 0) {
        g_dbus_method_invocation_return_dbus_error(call, "org.bluez.Error.Rejected", "BlueZ owner required");
        return;
    }
    if (strcmp(method, "NewConnection") == 0) {
        new_connection(s, parameters, call);
        return;
    }
    if (strcmp(method, "RequestDisconnection") == 0) {
        const char *device;
        g_variant_get(parameters, "(&o)", &device);
        if (strcmp(device, s->peer) == 0) {
            close_session(s, "bluez_disconnect");
        }
    } else if (strcmp(method, "Release") == 0) {
        close_session(s, "bluez_release");
    }
    g_dbus_method_invocation_return_value(call, NULL);
}

static void registered(GObject *object, GAsyncResult *result, gpointer unused)
{
    (void)unused;
    GError *error = NULL;
    GVariant *value = g_dbus_connection_call_finish(G_DBUS_CONNECTION(object), result, &error);
    if (value) {
        puts("OTD_READY draft=1 wire_version=0");
        g_variant_unref(value);
    } else {
        fprintf(stderr, "OTD_REGISTER_FAILED %s\n", error->message);
        g_error_free(error);
    }
}

static void bluez_up(GDBusConnection *bus, const gchar *name, const gchar *owner, gpointer data)
{
    (void)name;
    service *s = data;
    g_free(s->owner);
    s->owner = g_strdup(owner);
    GVariantBuilder settings;
    g_variant_builder_init(&settings, G_VARIANT_TYPE_VARDICT);
    g_variant_builder_add(&settings, "{sv}", "Name", g_variant_new_string("Overtooth Duplex"));
    g_variant_builder_add(&settings, "{sv}", "Role", g_variant_new_string("server"));
    g_variant_builder_add(&settings, "{sv}", "Channel", g_variant_new_uint16((guint16)s->channel));
    g_variant_builder_add(&settings, "{sv}", "RequireAuthentication", g_variant_new_boolean(TRUE));
    g_variant_builder_add(&settings, "{sv}", "RequireAuthorization", g_variant_new_boolean(TRUE));
    g_dbus_connection_call(bus, owner, "/org/bluez", PROFILE_MANAGER, "RegisterProfile",
                           g_variant_new("(osa{sv})", PROFILE_PATH, OTD_SERVICE_UUID, &settings),
                           NULL, G_DBUS_CALL_FLAGS_NONE, 5000, NULL, registered, NULL);
}

static void bluez_down(GDBusConnection *bus, const gchar *name, gpointer data)
{
    (void)bus;
    (void)name;
    service *s = data;
    g_clear_pointer(&s->owner, g_free);
    close_session(s, "bluez_down");
}

static gboolean finish(gpointer data)
{
    g_main_loop_quit(data);
    return G_SOURCE_CONTINUE;
}

int main(int argc, char **argv)
{
    service s = {.fd = -1, .channel = 23, .complexity = 2};
    GOptionEntry flags[] = {
        {"peer", 0, 0, G_OPTION_ARG_STRING, &s.peer, "Authorized BlueZ Device1 object path", "PATH"},
        {"mic", 0, 0, G_OPTION_ARG_STRING, &s.microphone, "ALSA capture device", "PCM"},
        {"channel", 0, 0, G_OPTION_ARG_INT, &s.channel, "RFCOMM SDP channel", "N"},
        {"complexity", 0, 0, G_OPTION_ARG_INT, &s.complexity, "Opus encoder complexity", "N"},
        {"trace", 0, 0, G_OPTION_ARG_NONE, &s.trace, "Collect per-frame submit estimates", NULL},
        {0},
    };
    setvbuf(stdout, NULL, _IOLBF, 0);
    GError *error = NULL;
    GOptionContext *options = g_option_context_new("- Overtooth Linux microphone uplink");
    g_option_context_add_main_entries(options, flags, NULL);
    bool valid = g_option_context_parse(options, &argc, &argv, &error) &&
                 argc == 1 && s.peer && g_variant_is_object_path(s.peer) &&
                 g_str_has_prefix(s.peer, "/org/bluez/hci") && strstr(s.peer, "/dev_") &&
                 s.microphone && s.channel >= 1 && s.channel <= 30 && s.complexity >= 0 && s.complexity <= 10;
    g_option_context_free(options);
    if (!valid) {
        fprintf(stderr, "invalid arguments%s%s\n", error ? ": " : "", error ? error->message : "");
        g_clear_error(&error);
        return EXIT_FAILURE;
    }
    size_t capacity = otd_opus_size();
    void *storage = malloc(capacity);
    if (!otd_opus_init(&s.opus, storage, capacity, (unsigned)s.complexity)) {
        free(storage);
        return EXIT_FAILURE;
    }
    s.bus = g_bus_get_sync(G_BUS_TYPE_SYSTEM, NULL, &error);
    if (!s.bus) {
        fprintf(stderr, "system_bus_failed %s\n", error->message);
        g_error_free(error);
        free(storage);
        return EXIT_FAILURE;
    }
    GDBusNodeInfo *node = g_dbus_node_info_new_for_xml(profile_xml, NULL);
    const GDBusInterfaceVTable callbacks = {.method_call = profile_method};
    guint object = g_dbus_connection_register_object(s.bus, PROFILE_PATH, node->interfaces[0],
                                                       &callbacks, &s, NULL, &error);
    if (!object) {
        fprintf(stderr, "profile_export_failed %s\n", error->message);
        g_error_free(error);
        return EXIT_FAILURE;
    }
    s.loop = g_main_loop_new(NULL, FALSE);
    guint watch = g_bus_watch_name_on_connection(s.bus, BLUEZ_NAME, G_BUS_NAME_WATCHER_FLAGS_NONE,
                                                 bluez_up, bluez_down, &s, NULL);
    guint term = g_unix_signal_add(SIGTERM, finish, s.loop);
    guint interrupt = g_unix_signal_add(SIGINT, finish, s.loop);
    g_main_loop_run(s.loop);
    close_session(&s, "service_stop");
    if (s.owner) {
        GVariant *value = g_dbus_connection_call_sync(s.bus, s.owner, "/org/bluez", PROFILE_MANAGER,
                                                      "UnregisterProfile", g_variant_new("(o)", PROFILE_PATH),
                                                      NULL, G_DBUS_CALL_FLAGS_NONE, 1500, NULL, NULL);
        if (value) {
            g_variant_unref(value);
        }
    }
    g_source_remove(term);
    g_source_remove(interrupt);
    g_bus_unwatch_name(watch);
    g_dbus_connection_unregister_object(s.bus, object);
    g_dbus_node_info_unref(node);
    g_main_loop_unref(s.loop);
    g_object_unref(s.bus);
    g_free(s.owner);
    g_free(s.peer);
    g_free(s.microphone);
    free(storage);
    return EXIT_SUCCESS;
}
