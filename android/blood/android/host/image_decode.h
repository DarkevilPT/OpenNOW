#pragma once

#include <stdbool.h>
#include <stdint.h>
#include <android/asset_manager.h>

bool blood_android_asset_image_decode(AAssetManager *manager, const char *path,
    uint8_t **out_rgba, uint32_t *out_w, uint32_t *out_h);
