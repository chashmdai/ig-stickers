cmake_minimum_required(VERSION 3.22)
project(stickerwebp C)

set(WEBP ${CMAKE_CURRENT_SOURCE_DIR}/libwebp)
file(GLOB WEBP_SOURCES CONFIGURE_DEPENDS
    ${WEBP}/sharpyuv/*.c
    ${WEBP}/src/dec/*.c
    ${WEBP}/src/demux/*.c
    ${WEBP}/src/dsp/*.c
    ${WEBP}/src/enc/*.c
    ${WEBP}/src/mux/*.c
    ${WEBP}/src/utils/*.c)

# Los binarios no deben revelar en qué carpeta ni con qué usuario se compilaron.
add_compile_options(-ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.)

add_library(webp_static STATIC ${WEBP_SOURCES})
target_include_directories(webp_static PUBLIC ${WEBP} ${WEBP}/src)
# El editor siempre necesita el códec optimizado, también en depuración.
target_compile_options(webp_static PRIVATE -O3 -w -fvisibility=hidden)
target_compile_definitions(webp_static PRIVATE WEBP_USE_THREAD=1 NDEBUG=1)

add_library(stickerwebp SHARED stickerwebp.c)
target_compile_options(stickerwebp PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
target_link_libraries(stickerwebp PRIVATE webp_static jnigraphics log)
