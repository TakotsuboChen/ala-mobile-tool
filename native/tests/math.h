// SPDX-License-Identifier: Apache-2.0
#pragma once

#define NAN __builtin_nanf("")
#define isfinite(value) __builtin_isfinite(value)
#define sqrtf(value) __builtin_sqrtf(value)
#define fabsf(value) __builtin_fabsf(value)

float fmaxf(float a, float b);
float fminf(float a, float b);
float sinf(float radians);
float cosf(float radians);
float atan2f(float y, float x);
float expm1f(float value);