idf_component_register(
    SRCS "main.c"
         "../../audio_router.c"
         "../../audio_session.c"
         "../../media_buffer.c"
         "../../media_resampler.c"
         "../../voice_framer.c"
    INCLUDE_DIRS "../.."
    REQUIRES esp_timer
)

# Optional prebuilt fixed-point libopus for the device-free QEMU benchmark.
set(otd_opus_include "$ENV{OVERTOOTH_OPUS_INCLUDE}")
set(otd_opus_library "$ENV{OVERTOOTH_OPUS_LIBRARY}")
if(otd_opus_include OR otd_opus_library)
    if(NOT EXISTS "${otd_opus_include}/opus.h" OR NOT EXISTS "${otd_opus_library}")
        message(FATAL_ERROR "Set both OVERTOOTH_OPUS_INCLUDE and OVERTOOTH_OPUS_LIBRARY")
    endif()
    add_prebuilt_library(overtooth_opus "${otd_opus_library}")
    target_sources(${COMPONENT_LIB} PRIVATE "duplex_bench.c"
        "../../duplex/otd_uplink.c" "../../duplex/otd_opus.c")
    target_include_directories(${COMPONENT_LIB} PRIVATE "../../duplex")
    target_include_directories(${COMPONENT_LIB} SYSTEM PRIVATE "${otd_opus_include}")
    target_compile_definitions(${COMPONENT_LIB} PRIVATE OVERTOOTH_DUPLEX_BENCH)
    target_link_libraries(${COMPONENT_LIB} PRIVATE overtooth_opus)
endif()
