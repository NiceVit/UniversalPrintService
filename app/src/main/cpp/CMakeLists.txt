cmake_minimum_required(VERSION 3.22.1)
project(gutenprintjni LANGUAGES C CXX)

# Static Gutenprint is produced by scripts/build-gutenprint.sh into prebuilt/<abi>/lib and prebuilt/include.
set(GP_PREBUILT "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt")
set(GP_LIB "${GP_PREBUILT}/${ANDROID_ABI}/lib/libgutenprint.a")

if(NOT EXISTS "${GP_LIB}")
    message(FATAL_ERROR
        "Gutenprint static library not found for ABI ${ANDROID_ABI}: ${GP_LIB}\n"
        "Run scripts/build-gutenprint.sh first (GitHub Actions does this automatically).")
endif()
if(NOT EXISTS "${GP_PREBUILT}/include/gutenprint/gutenprint.h")
    message(FATAL_ERROR "Gutenprint headers not found in ${GP_PREBUILT}/include/gutenprint")
endif()

add_library(gutenprint STATIC IMPORTED)
set_target_properties(gutenprint PROPERTIES IMPORTED_LOCATION "${GP_LIB}")

add_library(gutenprintjni SHARED gutenprint_jni.cpp)
target_include_directories(gutenprintjni PRIVATE "${GP_PREBUILT}/include")
target_compile_options(gutenprintjni PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(gutenprintjni PRIVATE gutenprint jnigraphics log m)
target_link_options(gutenprintjni PRIVATE -Wl,-z,max-page-size=16384)
