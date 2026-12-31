// Fast unpacking of Steam's download pieces: LZMA with 7-Zip's decoder (public domain) and the checksum.
#include <jni.h>
#include <stdlib.h>
#include "LzmaDec.h"
static void *get(ISzAllocPtr p, size_t n) { (void)p; return malloc(n); }
static void put(ISzAllocPtr p, void *a) { (void)p; free(a); }
static const ISzAlloc memory = { get, put };
// in: "VZa", 4 bytes, 5 bytes LZMA properties, data, then checksum (4), size (4), "zv". Returns the unpacked size, or a negative number.
JNIEXPORT jint JNICALL Java_in_dragonbra_javasteam_steam_cdn_DepotChunk_lzma(JNIEnv *e, jclass c, jbyteArray in, jint n, jbyteArray out) {
    (void)c; jsize room = (*e)->GetArrayLength(e, out); if (n < 22 || n > (*e)->GetArrayLength(e, in)) return -1;
    Byte *s = (*e)->GetPrimitiveArrayCritical(e, in, 0); if (!s) return -2; const Byte *f = s + n - 10; jint r = -3; UInt32 size = f[4] | f[5] << 8 | f[6] << 16 | (UInt32)f[7] << 24;
    if (f[8] == 'z' && f[9] == 'v' && size <= (UInt32)room) {
        Byte *d = (*e)->GetPrimitiveArrayCritical(e, out, 0);
        if (d) { SizeT dn = size, sn = n - 22; ELzmaStatus st; SRes x = LzmaDecode(d, &dn, s + 12, &sn, s + 7, 5, LZMA_FINISH_ANY, &st, &memory); r = x == SZ_OK && dn == size ? (jint)size : -10 - x; (*e)->ReleasePrimitiveArrayCritical(e, out, d, 0); }
    }
    (*e)->ReleasePrimitiveArrayCritical(e, in, s, JNI_ABORT); return r;
}
JNIEXPORT jint JNICALL Java_in_dragonbra_javasteam_util_Adler32_sum(JNIEnv *e, jclass c, jint start, jbyteArray a, jint n) {
    (void)c; const unsigned char *p = (*e)->GetPrimitiveArrayCritical(e, a, 0); if (!p) return 0; const void *all = p; uint32_t s1 = start & 0xffff, s2 = (uint32_t)start >> 16;
    while (n > 0) { int k = n < 5536 ? n : 5536; n -= k;
        for (; k >= 16; k -= 16, p += 16) { uint32_t a1 = 0, a2 = 0; for (int i = 0; i < 16; i++) { a1 += p[i]; a2 += (16 - i) * p[i]; } s2 += 16 * s1 + a2; s1 += a1; }
        while (k-- > 0) { s1 += *p++; s2 += s1; } s1 %= 65521; s2 %= 65521; }
    (*e)->ReleasePrimitiveArrayCritical(e, a, (void *)all, JNI_ABORT); return (jint)(s2 << 16 | s1);
}
