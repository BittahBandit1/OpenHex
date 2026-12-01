# Sonic Lost World — Recomp-Framework win32 target project
FW            = /Users/piestudios/Documents/deepseek-harness/default-workspace/Recomp-Framework
GAME_EXE      = orig.exe
APP_NAME      = SonicLostWorld
APP_FILE      = SonicLostWorld
GAME_SRC      = src/game.c src/slw_shims.c
BUNDLE_ID     = com.pi.games.slw-recomp
NATIVE        =
PATCHES       =
STARTS        = $(CURDIR)/starts.txt
# D3D9 graphics backend (make D3D9_BACKEND=dxvk for the DXVK one): metal runs on d3d9_mtl.cpp; dxvk routes the game's D3D9 calls to DXVK (D3D9->Vulkan) on top of KosmicKrisp (Vulkan->Metal).
D3D9_BACKEND ?= metal
include $(FW)/win32/win32.mk
