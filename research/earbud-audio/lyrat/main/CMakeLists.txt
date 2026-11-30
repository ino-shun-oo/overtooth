set(opus_include "$ENV{OVERTOOTH_OPUS_INCLUDE}")
set(opus_library "$ENV{OVERTOOTH_OPUS_LIBRARY}")
if(NOT EXISTS "${opus_include}/opus.h" OR NOT EXISTS "${opus_library}")
    message(FATAL_ERROR "Set OVERTOOTH_OPUS_INCLUDE and OVERTOOTH_OPUS_LIBRARY for this ESP32 toolchain")
endif()
idf_component_register(
    SRCS "main.c" "board_audio.c" "board_bt.c"
         "../../audio_router.c" "../../media_resampler.c" "../../media_buffer.c" "../../audio_session.c"
         "../../duplex/otd_uplink.c" "../../duplex/otd_opus.c"
    INCLUDE_DIRS "../.." "../../duplex"
    PRIV_REQUIRES bt nvs_flash esp_timer heap esp_driver_i2s esp_driver_i2c esp_driver_gpio
)
add_prebuilt_library(otd_esp32_opus "${opus_library}")
target_include_directories(${COMPONENT_LIB} SYSTEM PRIVATE "${opus_include}")
target_link_libraries(${COMPONENT_LIB} PRIVATE otd_esp32_opus)
