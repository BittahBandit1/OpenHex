# OpenHex (Sonic Lost World) — Recomp-Framework win32 target project
FW           ?= $(CURDIR)/../Recomp-Framework
GAME_EXE      = orig.exe
APP_NAME      = OpenHex
APP_FILE      = OpenHex
GAME_SRC      = src/game.c src/slw_shims.c src/slw_options.c src/mac_paths.c $(sort $(wildcard src/ft/ft_*.c))
BUNDLE_ID     = com.pi.games.openhex
NATIVE        =
PATCHES       =
STARTS        = $(CURDIR)/starts.txt
# D3D9 graphics backend (make D3D9_BACKEND=dxvk for the DXVK one): metal runs on d3d9_mtl.cpp; dxvk routes the game's D3D9 calls to DXVK (D3D9->Vulkan) on top of KosmicKrisp (Vulkan->Metal).
D3D9_BACKEND ?= metal
include $(FW)/win32/win32.mk
# FreeType (external/freetype, compiled by src/ft/*.c) for the game's freetype6.dll imports
CFLAGS += -I$(CURDIR)/external/freetype/include -I$(CURDIR)/src/ft
