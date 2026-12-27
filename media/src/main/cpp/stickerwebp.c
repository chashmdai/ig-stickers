// Puente JNI mínimo sobre libwebp: codificar, unir, leer e inspeccionar WebP.
#include <android/bitmap.h>
#include <jni.h>
#include <limits.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "webp/decode.h"
#include "webp/demux.h"
#include "webp/encode.h"
#include "webp/mux.h"

#define JNI(ret, name) JNIEXPORT ret JNICALL Java_app_igstickers_media_WebpNative_##name

static void throw_state(JNIEnv* env, const char* message) {
    jclass cls = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (cls != NULL) (*env)->ThrowNew(env, cls, message);
}

// Los Bitmap de Android guardan el color premultiplicado y libwebp lo espera sin premultiplicar.
static uint8_t unpremultiply(uint32_t c, uint32_t a) {
    const uint32_t v = (c * 255u + a / 2u) / a;
    return (uint8_t)(v > 255u ? 255u : v);
}

static int import_bitmap(JNIEnv* env, jobject bitmap, WebPPicture* pic, int opaque) {
    AndroidBitmapInfo info;
    void* pixels = NULL;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return 0;
    }
    pic->use_argb = 1;
    pic->width = (int)info.width;
    pic->height = (int)info.height;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;

    int ok;
    if (opaque) {
        ok = WebPPictureImportRGBX(pic, (const uint8_t*)pixels, (int)info.stride);
    } else {
        ok = WebPPictureAlloc(pic);
        if (ok) {
            for (uint32_t y = 0; y < info.height; ++y) {
                const uint8_t* src = (const uint8_t*)pixels + (size_t)y * info.stride;
                uint32_t* dst = pic->argb + (size_t)y * (size_t)pic->argb_stride;
                for (uint32_t x = 0; x < info.width; ++x, src += 4) {
                    const uint32_t a = src[3];
                    if (a == 0) {
                        dst[x] = 0;
                    } else if (a == 255) {
                        dst[x] = 0xff000000u | ((uint32_t)src[0] << 16) | ((uint32_t)src[1] << 8) | src[2];
                    } else {
                        dst[x] = (a << 24) | ((uint32_t)unpremultiply(src[0], a) << 16) |
                                 ((uint32_t)unpremultiply(src[1], a) << 8) | unpremultiply(src[2], a);
                    }
                }
            }
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok;
}

static int make_config(WebPConfig* config, jfloat quality, jint method, jboolean lossless) {
    if (!WebPConfigInit(config)) return 0;
    if (lossless) {
        if (!WebPConfigLosslessPreset(config, method)) return 0;
        config->exact = 0;
    } else {
        config->quality = quality;
        config->method = method;
        config->alpha_quality = 95;
    }
    config->thread_level = 0;
    return WebPValidateConfig(config);
}

static jbyteArray to_java(JNIEnv* env, const uint8_t* bytes, size_t size) {
    if (size > (size_t)INT_MAX) return NULL;
    jbyteArray out = (*env)->NewByteArray(env, (jsize)size);
    if (out != NULL) (*env)->SetByteArrayRegion(env, out, 0, (jsize)size, (const jbyte*)bytes);
    return out;
}

// ---------- Codificador animado ----------

typedef struct {
    WebPAnimEncoder* enc;
    WebPConfig config;
    int opaque;
    int width;
    int height;
} Encoder;

JNI(jlong, encoderNew)(JNIEnv* env, jclass cls, jint w, jint h, jfloat quality, jint method,
                       jboolean lossless, jboolean mixed, jboolean opaque) {
    (void)cls;
    Encoder* e = (Encoder*)calloc(1, sizeof(Encoder));
    WebPAnimEncoderOptions options;
    if (e == NULL || !make_config(&e->config, quality, method, lossless) ||
        !WebPAnimEncoderOptionsInit(&options)) {
        free(e);
        throw_state(env, "Configuración WebP no válida");
        return 0;
    }
    options.anim_params.loop_count = 0;
    options.anim_params.bgcolor = 0;
    options.allow_mixed = mixed && !lossless;
    options.kmin = 0;
    options.kmax = 0;
    e->opaque = opaque;
    e->width = w;
    e->height = h;
    e->enc = WebPAnimEncoderNew(w, h, &options);
    if (e->enc == NULL) {
        free(e);
        throw_state(env, "No se pudo crear el codificador WebP");
        return 0;
    }
    return (jlong)(intptr_t)e;
}

JNI(void, encoderAdd)(JNIEnv* env, jclass cls, jlong handle, jobject bitmap, jint timestamp_ms) {
    (void)cls;
    Encoder* e = (Encoder*)(intptr_t)handle;
    WebPPicture pic;
    if (!WebPPictureInit(&pic)) {
        throw_state(env, "WebPPictureInit");
        return;
    }
    if (!import_bitmap(env, bitmap, &pic, e->opaque) || pic.width != e->width || pic.height != e->height) {
        WebPPictureFree(&pic);
        throw_state(env, "Fotograma no válido");
        return;
    }
    if (!WebPAnimEncoderAdd(e->enc, &pic, timestamp_ms, &e->config)) {
        throw_state(env, WebPAnimEncoderGetError(e->enc));
    }
    WebPPictureFree(&pic);
}

JNI(jbyteArray, encoderFinish)(JNIEnv* env, jclass cls, jlong handle, jint end_ms) {
    (void)cls;
    Encoder* e = (Encoder*)(intptr_t)handle;
    WebPData data;
    WebPDataInit(&data);
    if (!WebPAnimEncoderAdd(e->enc, NULL, end_ms, NULL) || !WebPAnimEncoderAssemble(e->enc, &data)) {
        WebPDataClear(&data);
        throw_state(env, WebPAnimEncoderGetError(e->enc));
        return NULL;
    }
    jbyteArray out = to_java(env, data.bytes, data.size);
    WebPDataClear(&data);
    return out;
}

JNI(void, encoderFree)(JNIEnv* env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    Encoder* e = (Encoder*)(intptr_t)handle;
    if (e == NULL) return;
    WebPAnimEncoderDelete(e->enc);
    free(e);
}

// Une tramos ya codificados. Cada tramo opaco empieza con un fotograma completo, así que la unión es exacta.
JNI(jbyteArray, joinChunks)(JNIEnv* env, jclass cls, jobjectArray chunks, jintArray durations,
                             jint w, jint h) {
    (void)cls;
    WebPMux* mux = WebPMuxNew();
    if (mux == NULL) {
        throw_state(env, "WebPMuxNew");
        return NULL;
    }
    const jsize count = (*env)->GetArrayLength(env, chunks);
    int ok = 1;
    for (jsize i = 0; ok && i < count; ++i) {
        jbyteArray chunk = (jbyteArray)(*env)->GetObjectArrayElement(env, chunks, i);
        const jsize size = (*env)->GetArrayLength(env, chunk);
        jbyte* bytes = (*env)->GetByteArrayElements(env, chunk, NULL);
        const WebPData data = {(const uint8_t*)bytes, (size_t)size};
        WebPMux* part = bytes != NULL ? WebPMuxCreate(&data, 0) : NULL;
        int frames = 0;
        jint chunk_ms = 0;
        (*env)->GetIntArrayRegion(env, durations, i, 1, &chunk_ms);
        ok = part != NULL && WebPMuxNumChunks(part, WEBP_CHUNK_ANMF, &frames) == WEBP_MUX_OK;
        // libwebp convierte en imagen fija, sin duración, un tramo cuyos fotogramas son idénticos.
        const int still = ok && frames == 0;
        for (int n = 1; ok && n <= (still ? 1 : frames); ++n) {
            WebPMuxFrameInfo frame;
            memset(&frame, 0, sizeof(frame));
            ok = WebPMuxGetFrame(part, (uint32_t)n, &frame) == WEBP_MUX_OK;
            if (ok) {
                if (still) {
                    frame.id = WEBP_CHUNK_ANMF;
                    frame.duration = chunk_ms;
                    frame.dispose_method = WEBP_MUX_DISPOSE_NONE;
                    frame.blend_method = WEBP_MUX_NO_BLEND;
                }
                ok = WebPMuxPushFrame(mux, &frame, 1) == WEBP_MUX_OK;
            }
            WebPDataClear(&frame.bitstream);
        }
        WebPMuxDelete(part);
        if (bytes != NULL) (*env)->ReleaseByteArrayElements(env, chunk, bytes, JNI_ABORT);
        (*env)->DeleteLocalRef(env, chunk);
    }
    jbyteArray out = NULL;
    if (ok) {
        const WebPMuxAnimParams params = {0, 0};
        WebPData assembled;
        WebPDataInit(&assembled);
        ok = WebPMuxSetAnimationParams(mux, &params) == WEBP_MUX_OK &&
             WebPMuxSetCanvasSize(mux, w, h) == WEBP_MUX_OK &&
             WebPMuxAssemble(mux, &assembled) == WEBP_MUX_OK;
        if (ok) out = to_java(env, assembled.bytes, assembled.size);
        WebPDataClear(&assembled);
    }
    WebPMuxDelete(mux);
    if (!ok) throw_state(env, "No se pudieron unir los tramos WebP");
    return out;
}

// ---------- Imagen estática ----------

JNI(jbyteArray, encodeStill)(JNIEnv* env, jclass cls, jobject bitmap, jfloat quality, jboolean lossless,
                             jboolean opaque) {
    (void)cls;
    WebPConfig config;
    WebPPicture pic;
    WebPMemoryWriter writer;
    if (!make_config(&config, quality, 6, lossless) || !WebPPictureInit(&pic)) {
        throw_state(env, "Configuración WebP no válida");
        return NULL;
    }
    if (!lossless) config.use_sharp_yuv = 1;
    WebPMemoryWriterInit(&writer);
    pic.writer = WebPMemoryWrite;
    pic.custom_ptr = &writer;
    jbyteArray out = NULL;
    if (import_bitmap(env, bitmap, &pic, opaque) && WebPEncode(&config, &pic)) {
        out = to_java(env, writer.mem, writer.size);
    } else {
        throw_state(env, "No se pudo codificar la imagen");
    }
    WebPPictureFree(&pic);
    WebPMemoryWriterClear(&writer);
    return out;
}

// ---------- Decodificador ----------

typedef struct {
    uint8_t* bytes;
    size_t size;
    WebPAnimDecoder* dec;
    WebPAnimInfo info;
} Decoder;

JNI(jlong, decoderNew)(JNIEnv* env, jclass cls, jbyteArray source) {
    (void)cls;
    const jsize size = (*env)->GetArrayLength(env, source);
    Decoder* d = (Decoder*)calloc(1, sizeof(Decoder));
    if (d == NULL) return 0;
    d->bytes = (uint8_t*)malloc((size_t)size);
    if (d->bytes == NULL) {
        free(d);
        return 0;
    }
    d->size = (size_t)size;
    (*env)->GetByteArrayRegion(env, source, 0, size, (jbyte*)d->bytes);

    WebPData data = {d->bytes, d->size};
    WebPAnimDecoderOptions options;
    if (WebPAnimDecoderOptionsInit(&options)) {
        options.color_mode = MODE_rgbA;
        options.use_threads = 1;
        d->dec = WebPAnimDecoderNew(&data, &options);
    }
    if (d->dec == NULL || !WebPAnimDecoderGetInfo(d->dec, &d->info)) {
        if (d->dec != NULL) WebPAnimDecoderDelete(d->dec);
        free(d->bytes);
        free(d);
        return 0;
    }
    return (jlong)(intptr_t)d;
}

// [ancho, alto, fotogramas, repeticiones, tieneAlfa, duración de cada fotograma...]
JNI(jintArray, decoderInfo)(JNIEnv* env, jclass cls, jlong handle) {
    (void)cls;
    Decoder* d = (Decoder*)(intptr_t)handle;
    const WebPDemuxer* demux = WebPAnimDecoderGetDemuxer(d->dec);
    // El indicador del archivo no basta: un fotograma que no cubre el lienzo también deja zonas transparentes.
    int transparent = 0;
    const int n = (int)d->info.frame_count;
    jint* values = (jint*)calloc((size_t)n + 5, sizeof(jint));
    if (values == NULL) return NULL;
    values[0] = (jint)d->info.canvas_width;
    values[1] = (jint)d->info.canvas_height;
    values[2] = n;
    values[3] = (jint)d->info.loop_count;
    WebPIterator it;
    if (WebPDemuxGetFrame(demux, 1, &it)) {
        do {
            if (it.frame_num >= 1 && it.frame_num <= n) values[4 + it.frame_num] = it.duration;
            const int covers = it.x_offset == 0 && it.y_offset == 0 && it.width == values[0] && it.height == values[1];
            if (it.dispose_method == WEBP_MUX_DISPOSE_BACKGROUND || (it.frame_num == 1 && (it.has_alpha || !covers)) ||
                (it.has_alpha && it.blend_method == WEBP_MUX_NO_BLEND)) {
                transparent = 1;
            }
        } while (WebPDemuxNextFrame(&it));
        WebPDemuxReleaseIterator(&it);
    }
    values[4] = transparent;
    jintArray out = (*env)->NewIntArray(env, n + 5);
    if (out != NULL) (*env)->SetIntArrayRegion(env, out, 0, n + 5, values);
    free(values);
    return out;
}

JNI(jboolean, decoderNext)(JNIEnv* env, jclass cls, jlong handle, jobject bitmap) {
    (void)cls;
    Decoder* d = (Decoder*)(intptr_t)handle;
    uint8_t* frame = NULL;
    int timestamp = 0;
    if (!WebPAnimDecoderHasMoreFrames(d->dec) || !WebPAnimDecoderGetNext(d->dec, &frame, &timestamp)) {
        return JNI_FALSE;
    }
    if (bitmap == NULL) return JNI_TRUE;
    AndroidBitmapInfo info;
    void* pixels = NULL;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width != d->info.canvas_width ||
        info.height != d->info.canvas_height ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        throw_state(env, "Bitmap de destino no válido");
        return JNI_FALSE;
    }
    const size_t row = (size_t)d->info.canvas_width * 4u;
    for (uint32_t y = 0; y < info.height; ++y) {
        memcpy((uint8_t*)pixels + (size_t)y * info.stride, frame + (size_t)y * row, row);
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNI(void, decoderReset)(JNIEnv* env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    WebPAnimDecoderReset(((Decoder*)(intptr_t)handle)->dec);
}

JNI(void, decoderFree)(JNIEnv* env, jclass cls, jlong handle) {
    (void)env;
    (void)cls;
    Decoder* d = (Decoder*)(intptr_t)handle;
    if (d == NULL) return;
    WebPAnimDecoderDelete(d->dec);
    free(d->bytes);
    free(d);
}
