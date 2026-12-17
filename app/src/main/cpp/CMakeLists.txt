# Owl widgets' native helpers, from Omalauncher (MIT, Simon Schubert and contributors): scenes and meshes
# (scene3d.c, mesh3d.c) and Frost's blur (pixels.c). Each has a Kotlin fallback if it fails to load.
cmake_minimum_required(VERSION 3.22)
project(omaxr_owl C)
add_link_options($<$<NOT:$<CONFIG:Debug>>:-Wl,--strip-all>)
add_library(scene3d SHARED scene3d.c mesh3d.c)
target_compile_options(scene3d PRIVATE -O3 -Wall -ffp-contract=off)
target_link_libraries(scene3d m)
add_library(pixels SHARED pixels.c)
target_compile_options(pixels PRIVATE -O3 -Wall -ffp-contract=off)
