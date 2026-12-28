#include "image_decode.h"

#define STB_IMAGE_IMPLEMENTATION
#define STBI_ONLY_JPEG
#define STBI_NO_STDIO
#include "stb_image.h"

#include <stdlib.h>

bool blood_android_asset_image_decode(AAssetManager *manager, const char *path,
    uint8_t **out_rgba, uint32_t *out_w, uint32_t *out_h) {
    if (!manager || !path || !out_rgba || !out_w || !out_h) return false;
    AAsset *asset = AAssetManager_open(manager, path, AASSET_MODE_BUFFER);
    if (!asset) return false;
    const void *data = AAsset_getBuffer(asset);
    off_t size = AAsset_getLength(asset);
    if (!data || size <= 0 || size > 0x7fffffff) {
        AAsset_close(asset);
        return false;
    }
    int w = 0, h = 0, channels = 0;
    unsigned char *pixels = stbi_load_from_memory(
        (const stbi_uc *)data, (int)size, &w, &h, &channels, 4);
    AAsset_close(asset);
    if (!pixels || w <= 0 || h <= 0) {
        free(pixels);
        return false;
    }
    *out_rgba = (uint8_t *)pixels;
    *out_w = (uint32_t)w;
    *out_h = (uint32_t)h;
    return true;
}
