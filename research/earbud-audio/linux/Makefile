CC ?= cc
PKGS = gio-2.0 alsa opus
CPPFLAGS += -D_GNU_SOURCE -I.. -I../duplex
CFLAGS ?= -O2
CFLAGS += -std=c11 -Wall -Wextra -Wconversion -Werror
PKG_FLAGS = $(shell pkg-config --cflags $(PKGS) | sed 's/-I/-isystem /g')
LDLIBS += $(shell pkg-config --libs $(PKGS))
SOURCES = pi_rfcomm.c pi_pcm.c ../audio_router.c ../duplex/otd_uplink.c ../duplex/otd_opus.c
HEADERS = pi_pcm.h ../audio_router.h ../mic_filters.h ../duplex/otd_uplink.h ../duplex/otd_opus.h
APP = build/otd-pi-rfcomm

.PHONY: all
all: $(APP)

$(APP): $(SOURCES) $(HEADERS) Makefile
	mkdir -p build
	$(CC) $(CPPFLAGS) $(CFLAGS) $(PKG_FLAGS) $(LDFLAGS) $(SOURCES) $(LDLIBS) -o $@
