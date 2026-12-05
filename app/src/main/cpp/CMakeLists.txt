cmake_minimum_required(VERSION 3.10)
project(mora_pty)

add_library(mora_pty SHARED pty.cpp)

target_link_libraries(mora_pty log)
