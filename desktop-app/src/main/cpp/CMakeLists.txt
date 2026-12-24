cmake_minimum_required(VERSION 3.15)
project(player_bridge CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(JNI REQUIRED)

include_directories(
    ${CMAKE_CURRENT_SOURCE_DIR}/include
    ${JNI_INCLUDE_DIRS}
)

if(WIN32)
    include_directories(${CMAKE_CURRENT_SOURCE_DIR}/webview2/build/native/include)
    
    set(SOURCES
        common/mpv_core.cpp
        windows/surface_win32.cpp
        windows/webview_win32.cpp
    )
    
    add_library(player_bridge SHARED ${SOURCES})
    target_link_libraries(player_bridge PRIVATE
        ole32 user32 dwmapi advapi32 gdi32 uuid
    )
    set_target_properties(player_bridge PROPERTIES
        PREFIX ""
        SUFFIX ".dll"
    )
elseif(UNIX AND NOT APPLE)
    find_package(PkgConfig REQUIRED)
    pkg_check_modules(CS3_LINUX REQUIRED IMPORTED_TARGET gtk+-3.0 webkit2gtk-4.1 x11 xcomposite xext gl)

    set(SOURCES
        common/mpv_core.cpp
        linux/surface_linux.cpp
        linux/mpv_gl_render.cpp
    )

    add_library(player_bridge SHARED ${SOURCES})
    target_link_libraries(player_bridge PRIVATE
        PkgConfig::CS3_LINUX pthread dl
    )
    set_target_properties(player_bridge PROPERTIES
        PREFIX "lib"
        SUFFIX ".so"
    )
endif()
