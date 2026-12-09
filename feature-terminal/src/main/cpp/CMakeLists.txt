cmake_minimum_required(VERSION 3.22.1)
project("agydock_pty" LANGUAGES C)

add_library(agydock_pty SHARED agydock_pty.c)

target_link_libraries(agydock_pty log)
target_link_options(agydock_pty PRIVATE "-Wl,-z,max-page-size=16384")
