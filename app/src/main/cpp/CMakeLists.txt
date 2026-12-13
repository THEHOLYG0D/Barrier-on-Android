cmake_minimum_required(VERSION 3.22.1)
project("barrier_uinput")

add_executable(uinput_helper uinput_helper.c)

set_target_properties(uinput_helper PROPERTIES
    OUTPUT_NAME "uinput_helper"
    PREFIX "lib"
    SUFFIX ".so"
)
