// SPDX-License-Identifier: Apache-2.0
#define _GNU_SOURCE
#include "camera_runtime.h"

#include <elf.h>
#include <link.h>
#include <stddef.h>
#include <string.h>


static bool has_readable_note(const struct dl_phdr_info *info, const ElfW(Phdr) *note) {
    if (note->p_filesz < sizeof(ElfW(Nhdr)) || note->p_filesz > 4096) return false;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *load = &info->dlpi_phdr[i];
        if (load->p_type == PT_LOAD && (load->p_flags & PF_R) && note->p_vaddr >= load->p_vaddr &&
            note->p_filesz <= load->p_memsz &&
            note->p_vaddr - load->p_vaddr <= load->p_memsz - note->p_filesz) return true;
    }
    return false;
}

bool camera_image_matches(const struct dl_phdr_info *info, const unsigned char *expected, size_t expected_size) {
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *note = &info->dlpi_phdr[i];
        if (note->p_type != PT_NOTE || !has_readable_note(info, note)) continue;
        const unsigned char *bytes = (const void *) (info->dlpi_addr + note->p_vaddr);
        size_t remaining = note->p_filesz;
        while (remaining >= sizeof(ElfW(Nhdr))) {
            ElfW(Nhdr) header;
            memcpy(&header, bytes, sizeof(header));
            bytes += sizeof(header);
            remaining -= sizeof(header);
            if (header.n_namesz > remaining || header.n_descsz > remaining) break;
            size_t names = (header.n_namesz + 3u) & ~3u;
            size_t desc = (header.n_descsz + 3u) & ~3u;
            if (names > remaining || desc > remaining - names) break;
            if (header.n_type == NT_GNU_BUILD_ID && header.n_namesz == 4 &&
                header.n_descsz == expected_size && memcmp(bytes, "GNU", 4) == 0 &&
                memcmp(bytes + names, expected, expected_size) == 0) return true;
            bytes += names + desc;
            remaining -= names + desc;
        }
    }
    return false;
}

typedef struct {
    camera_engine_t *engine;
    const unsigned char *id;
    size_t id_size;
    int result;
} probe_t;

static int inspect_module(struct dl_phdr_info *info, size_t size, void *data) {
    (void) size;
    if (info->dlpi_name == NULL) return 0;
    const char *name = strrchr(info->dlpi_name, '/');
    if (strcmp(name != NULL ? name + 1 : info->dlpi_name, "libil2cpp.so") != 0) return 0;
    probe_t *probe = data;
    probe->result = -1;
    if (!camera_image_matches(info, probe->id, probe->id_size)) return 1;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *load = &info->dlpi_phdr[i];
        if (load->p_type == PT_LOAD && (load->p_flags & (PF_R | PF_X)) == (PF_R | PF_X) &&
            load->p_memsz > 16 && load->p_vaddr <= UINTPTR_MAX - load->p_memsz) {
            *probe->engine = (camera_engine_t) {
                .base = info->dlpi_addr,
                .code_start = load->p_vaddr,
                .code_limit = load->p_vaddr + load->p_memsz,
            };
            probe->result = 1;
            break;
        }
    }
    return 1;
}

int camera_engine_find(camera_engine_t *engine, const unsigned char *id, size_t id_size) {
    *engine = (camera_engine_t) {0};
    probe_t probe = {.engine = engine, .id = id, .id_size = id_size};
    dl_iterate_phdr(inspect_module, &probe);
    return probe.result;
}

bool camera_engine_code(const camera_engine_t *engine, uintptr_t rva) {
    return (rva & 3u) == 0 && rva >= engine->code_start && engine->code_limit > 16 &&
           rva <= engine->code_limit - 16 && engine->base <= UINTPTR_MAX - rva;
}
