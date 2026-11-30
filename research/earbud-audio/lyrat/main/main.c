#include "board.h"

#include "esp_log.h"
#include "sdkconfig.h"

void app_main(void)
{
    uint8_t peer[6];
    bool allow = board_parse_address(CONFIG_OTD_PEER, peer);
    board_audio_start(!allow);
    if (allow) {
        board_bt_start(peer);
    } else {
        ESP_LOGI("otd", "Wired check. Use a local authorized host address to enable Bluetooth.");
    }
}
