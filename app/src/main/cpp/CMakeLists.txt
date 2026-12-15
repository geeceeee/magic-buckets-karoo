# Bridge between the app's Kotlin code and Xert's real-time engine.
#
# Xert's library and header are licensed to this app only and are not in the
# repository: put them in xert/ (git ignores it) as
#   xert/include/xert_engine.h
#   xert/libs/<abi>/libxertengine.a
# The Gradle build only builds this when the header is there; without it the
# app still works, just without live fill.
cmake_minimum_required(VERSION 3.22.1)
project(magicbuckets_xert C CXX)

set(XERT_DIR ${CMAKE_CURRENT_SOURCE_DIR}/xert)

add_library(xertengine STATIC IMPORTED)
set_target_properties(xertengine PROPERTIES
    IMPORTED_LOCATION ${XERT_DIR}/libs/${ANDROID_ABI}/libxertengine.a)

add_library(magicbuckets_xert SHARED xert_jni.c)
target_include_directories(magicbuckets_xert PRIVATE ${XERT_DIR}/include)
target_link_libraries(magicbuckets_xert xertengine m)
# The engine is C++ inside: link with the C++ compiler so its runtime comes along.
set_target_properties(magicbuckets_xert PROPERTIES LINKER_LANGUAGE CXX)
target_link_options(magicbuckets_xert PRIVATE -Wl,-z,max-page-size=16384)
