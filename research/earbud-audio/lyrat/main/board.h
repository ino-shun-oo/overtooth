#ifndef OVERTOOTH_LYRAT_BOARD_H
#define OVERTOOTH_LYRAT_BOARD_H

#include "otd_uplink.h"

typedef struct {
    uint64_t first_us;
    uint32_t epoch;
    uint32_t index;
    bool valid;
    int16_t pcm[OTD_BLOCK_SAMPLES];
} board_mic_block;

void board_audio_start(bool wired_test);
void board_capture_gate(uint32_t epoch);
bool board_capture_receive(board_mic_block *block);
void board_stereo_epoch(uint32_t epoch);
void board_stereo_push(uint32_t epoch, uint32_t timestamp, unsigned rate,
                       const int16_t *pcm, size_t frames);
bool board_parse_address(const char *value, uint8_t bytes[6]);
void board_bt_start(const uint8_t address[6]);

#endif
