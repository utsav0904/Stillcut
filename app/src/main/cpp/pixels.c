#include <jni.h>
#include <android/bitmap.h>
#include <stdint.h>
#if defined(__aarch64__)
#include <arm_neon.h>

// Signed 32-bit intermediates match the scalar full- and limited-range matrices.
static inline uint8x8_t channel8(int16x8_t y, int16x8_t u, int16x8_t v,
                                  int factor, int cu, int cv) {
    int32x4_t lo = vmull_n_s16(vget_low_s16(y), factor);
    int32x4_t hi = vmull_high_n_s16(y, factor);
    lo = vmlal_n_s16(lo, vget_low_s16(u), cu);
    hi = vmlal_high_n_s16(hi, u, cu);
    lo = vmlal_n_s16(lo, vget_low_s16(v), cv);
    hi = vmlal_high_n_s16(hi, v, cv);
    return vqmovun_s16(vcombine_s16(vrshrn_n_s32(lo, 8), vrshrn_n_s32(hi, 8)));
}
#endif

// Convert the decoder's planes directly into the reusable, correctly oriented RGBA bitmap.
// All offsets include the crop origin. Never assume U and V share the same row layout.
static inline uint32_t clamp8(int value) {
    return value < 0 ? 0 : (value > 255 ? 255 : value);
}

typedef struct {
    const uint8_t *data;
    int stride, step;
} Plane;

static int plane(JNIEnv *env, jobject buf, const jint *layout, int width, int height, Plane *out) {
    const uint8_t *data = (*env)->GetDirectBufferAddress(env, buf);
    const int64_t cap = (*env)->GetDirectBufferCapacity(env, buf);
    int start = layout[0], stride = layout[1], step = layout[2];
    if (!data || start < 0 || stride <= 0 || step <= 0 ||
        start + (int64_t)(height-1)*stride + (int64_t)(width-1)*step >= cap) return 0;
    *out = (Plane){data + start, stride, step};
    return 1;
}

JNIEXPORT jboolean JNICALL Java_dev_stillcut_Pixels_convert(
    JNIEnv *env, jobject self, jobject bitmap, jobject y, jobject u, jobject v, jintArray layout) {
    (void)self;
    jint args[16];
    if ((*env)->GetArrayLength(env, layout) != 16) return JNI_FALSE;
    (*env)->GetIntArrayRegion(env, layout, 0, 16, args);
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != 0 ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return JNI_FALSE;
    int rotation = args[9], row = (int)info.stride / 4;
    int swap = rotation == 90 || rotation == 270;
    int w = swap ? info.height : info.width, h = swap ? info.width : info.height;
    Plane Y, U, V;
    if (!plane(env, y, args, w, h, &Y) ||
        !plane(env, u, args+3, (w+1)/2, (h+1)/2, &U) ||
        !plane(env, v, args+6, (w+1)/2, (h+1)/2, &V)) return JNI_FALSE;
    int dx = 1, dy = row, base = 0;
    switch (rotation) {
        case 0: break;
        case 90: dx = row; dy = -1; base = h-1; break;
        case 180: dx = -1; dy = -row; base = (h-1)*row+w-1; break;
        case 270: dx = -row; dy = 1; base = (w-1)*row; break;
        default: return JNI_FALSE;
    }
    void *memory = NULL;
    if (AndroidBitmap_lockPixels(env, bitmap, &memory) != 0) return JNI_FALSE;
    uint32_t *pixels = memory;
    int factor = args[10], offset = args[11];
    for (int i = 0; i < h; ++i) {
        const uint8_t *luma = Y.data + i*Y.stride;
        const uint8_t *blue = U.data + i/2*U.stride;
        const uint8_t *red = V.data + i/2*V.stride;
        uint32_t *dest = pixels + base + i*dy;
        int j = 0;
#if defined(__aarch64__)
        if (dx == 1 && Y.step == 1 && U.step <= 2 && V.step <= 2) {
            for (; j + 8 <= w; j += 8) {
                int16_t ub[8], vr[8];
                for (int k = 0; k < 4; ++k) {
                    ub[2*k] = ub[2*k+1] = blue[(j/2+k)*U.step] - 128;
                    vr[2*k] = vr[2*k+1] = red[(j/2+k)*V.step] - 128;
                }
                int16x8_t y8 = vsubq_s16(vreinterpretq_s16_u16(vmovl_u8(vld1_u8(luma+j))), vdupq_n_s16(offset));
                int16x8_t u8 = vld1q_s16(ub), v8 = vld1q_s16(vr);
                uint8x8x4_t rgba;
                rgba.val[0] = channel8(y8, u8, v8, factor, 0, args[12]);
                rgba.val[1] = channel8(y8, u8, v8, factor, -args[13], -args[14]);
                rgba.val[2] = channel8(y8, u8, v8, factor, args[15], 0);
                rgba.val[3] = vdup_n_u8(255);
                vst4_u8((uint8_t *)(dest+j), rgba);
            }
        }
#endif
        for (; j < w; ++j) {
            int l = factor * (luma[j*Y.step] - offset) + 128;
            int b = blue[j/2*U.step]-128, a = red[j/2*V.step]-128;
            uint32_t r = clamp8((l+args[12]*a)>>8);
            uint32_t g = clamp8((l-args[13]*b-args[14]*a)>>8);
            uint32_t c = clamp8((l+args[15]*b)>>8);
            dest[j*dx] = 0xff000000u | (c<<16) | (g<<8) | r;
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}
