#!/usr/bin/env python3
# Re-apply the register-preservation fixes that `make gen` wipes.
# F_9601a0 (code_0073.c): Steam-callback loop stack imbalance clobbers edi/ebx/esi.
# F_525250 (code_0016.c): SteamFriends method call stack imbalance clobbers esi.
import re, sys

def patch(path, fn_marker, extra, return_edits):
    s = open(path).read()
    # insert the save locals right after the register-load line that follows the fn marker
    marker = 'c->fn = 0x%xu;\n' % fn_marker
    idx = s.index(marker)
    load_end = s.index('\n', idx) + 1
    # the next line is the R_* declaration
    decl_end = s.index('\n', load_end) + 1
    if extra not in s:
        s = s[:decl_end] + extra + '\n' + s[decl_end:]
    for old, new in return_edits:
        if new in s:
            continue
        assert old in s, (path, old[:60])
        s = s.replace(old, new, 1)
    open(path, 'w').write(s)
    print("patched", path)

# F_9601a0: preserve edi/ebx/esi (guest callee-saved) across the Steam-callback loop imbalance
patch('gen/code_0073.c', 0x9601a0,
      '    uint32_t saved_edi = R_edi, saved_ebx = R_ebx, saved_esi = R_esi; /* [fix] preserve callee-saved regs */',
      [(
        'C.ebx = R_ebx; C.esp = R_esp; C.ebp = R_ebp; C.esi = R_esi; C.edi = R_edi; return; } /*@960297*/',
        'C.ebx = saved_ebx; C.esp = R_esp; C.ebp = R_ebp; C.esi = saved_esi; C.edi = saved_edi; return; } /*@960297*/',
      )])

# F_525250: preserve esi across the SteamFriends method call imbalance
patch('gen/code_0016.c', 0x525250,
      '    uint32_t saved_esi = R_esi; /* [fix] preserve caller esi across SteamFriends method call imbalance */',
      [(
        'C.esi = R_esi; C.edi = R_edi; return; } /*@5252aa*/',
        'C.esi = saved_esi; C.edi = R_edi; return; } /*@5252aa*/',
      ), (
        'C.esi = R_esi; C.edi = R_edi; return; } /*@5253d0*/',
        'C.esi = saved_esi; C.edi = R_edi; return; } /*@5253d0*/',
      ), (
        'C.esi = R_esi; C.edi = R_edi; return; } /*@5253d8*/',
        'C.esi = saved_esi; C.edi = R_edi; return; } /*@5253d8*/',
      )])

# F_9a46xx (ASR audio): skip the output-voice method call when the voice slot or its vtable is not valid
import glob as _glob
_anchor = '    if (zf) goto L_9a4733; /*@9a471b*/\n'
_guard = ('    { uint32_t ov = rd32((uint32_t)(R_esi*4u + 0xff0a00u)); if (ov == 0u || ov >= 0xff000000u || ov < 0x1000u) goto L_9a4733;\n'
          '      uint32_t mt = rd32((uint32_t)(ov + 0x4u)); if (mt < 0x401000u || mt >= 0xd513b1u) goto L_9a4733; }   /* ASR output voice / its method not valid: skip */\n')
for _p in sorted(_glob.glob('gen/code_*.c')):
    _s = open(_p).read()
    if _anchor in _s:
        if _guard not in _s:
            _s = _s.replace(_anchor, _anchor + _guard, 1); open(_p, 'w').write(_s); print("patched", _p, "(ASR voice guard)")
        break
else:
    sys.exit("ASR voice guard: anchor not found")

# F_4ace10 (frame limiter): RT_TARGET_FPS=<n> replaces the game's 60 fps target (float at 0xf6a17c, read by the
# limiter and its callers); unset keeps the game's own value. slw_target_fps() is in src/slw_shims.c
_anchor = '    c->fn = 0x4ace10u;\n'
_hook = '    { extern float slw_target_fps(void); float t_ = slw_target_fps(); if (t_ > 0) wrf(0xf6a17cu, t_); }   /* [fix] RT_TARGET_FPS */\n'
for _p in sorted(_glob.glob('gen/code_*.c')):
    _s = open(_p).read()
    if _anchor in _s:
        if _hook not in _s:
            _s = _s.replace(_anchor, _anchor + _hook, 1); open(_p, 'w').write(_s); print("patched", _p, "(RT_TARGET_FPS)")
        break
else:
    sys.exit("RT_TARGET_FPS: anchor not found")


# F_401660 (applies the screen settings: aspect, D3D9 ResetEx): remember its arguments so a resolution picked in
# the Display menu can be applied live by calling it again (slw_screen_apply_* in src/slw_shims.c)
_anchor = '    c->fn = 0x401660u;\n'
_hook = '    { extern void slw_screen_apply_seen(CPU *); slw_screen_apply_seen(c); }   /* [fix] live resolution */\n'
for _p in sorted(_glob.glob('gen/code_*.c')):
    _s = open(_p).read()
    if _anchor in _s:
        if _hook not in _s:
            _s = _s.replace(_anchor, _anchor + _hook, 1); open(_p, 'w').write(_s); print("patched", _p, "(live resolution)")
        break
else:
    sys.exit("live resolution: anchor not found")

# OpenHex's settings in the game's Options menu (src/slw_options.c), at the start of these functions of its Video page
for _fn, _hook in ((0x409f80, 'extern int slw_options_update(CPU *); if (slw_options_update(c)) { C.esp += 8; return; }'),
                   (0x404bd0, 'extern int slw_options_changed(CPU *); if (slw_options_changed(c)) { C.eax = 1; C.esp += 4; return; }'),
                   (0x4078a0, 'extern int slw_options_open(CPU *); if (slw_options_open(c)) { C.esp += 8; return; }'),
                   (0x5255c0, 'extern void slw_ui_text(CPU *); slw_ui_text(c);')):
    _anchor = '    c->fn = 0x%xu;\n' % _fn
    _hook = '    { %s }   /* [fix] options menu */\n' % _hook
    for _p in sorted(_glob.glob('gen/code_*.c')):
        _s = open(_p).read()
        if _anchor in _s:
            if _hook not in _s:
                _s = _s.replace(_anchor, _anchor + _hook, 1); open(_p, 'w').write(_s); print("patched", _p, "(options menu, F_%x)" % _fn)
            break
    else:
        sys.exit("options menu: F_%x not found" % _fn)
