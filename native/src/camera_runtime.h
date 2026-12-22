// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

struct dl_phdr_info;

typedef struct {
    uintptr_t base, code_start, code_limit;
} camera_engine_t;


int camera_engine_find(camera_engine_t *engine, const unsigned char *id, size_t id_size);
bool camera_engine_code(const camera_engine_t *engine, uintptr_t rva);
bool camera_image_matches(const struct dl_phdr_info *info, const unsigned char *expected, size_t expected_size);
