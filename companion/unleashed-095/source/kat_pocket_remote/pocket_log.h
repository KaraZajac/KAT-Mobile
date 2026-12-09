// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <storage/storage.h>

#define POCKET_LOG_PATH EXT_PATH("apps_data/kat_pocket_rx/events.bin")
typedef struct {
    uint32_t time, hz, kind; // Unix seconds, carrier, 1 = Princeton timing, 0 = unidentified activity
} PocketEntry;
typedef struct {
    File* file;
    uint32_t generation, count, clock_offset, known_hits, unknown_hits, quiet_since;
    bool allow_unknown, active, pending, named, failed;
    PocketEntry event;
    uint16_t frames[8][50];
    uint32_t times[8];
    uint8_t head,tail;
    uint32_t saved_frames;
    bool overflow,incomplete;
} PocketLog;

static bool pocket_open(PocketLog* j, Storage* sd) {
    if(j->file) return true;
    storage_common_mkdir(sd, EXT_PATH("apps_data/kat_pocket_rx"));
    j->file = storage_file_alloc(sd);
    if(!storage_file_open(j->file, POCKET_LOG_PATH, FSAM_READ_WRITE, FSOM_OPEN_ALWAYS)) goto fail;
    uint64_t size = storage_file_size(j->file);
    if(size == 0) {
        j->generation = furi_hal_random_get() | 1;
        if(storage_file_write(j->file, &j->generation, 4) != 4 || !storage_file_sync(j->file)) goto fail;
        j->count = 0;
    } else {
        if(size < 4 || size > UINT32_MAX || storage_file_read(j->file, &j->generation, 4) != 4 || !j->generation) goto fail;
        j->count = (size - 4) / sizeof(PocketEntry);
        uint32_t end = 4 + j->count * sizeof(PocketEntry);
        if(size != end && (!storage_file_seek(j->file,end,true) || !storage_file_truncate(j->file))) goto fail;
    }
    storage_file_close(j->file);
    return true;
fail:
    storage_file_free(j->file);
    j->file = NULL;
    return false;
}
#define POCKET_WAVES EXT_PATH("apps_data/kat_pocket_rx/waves")
static bool pocket_wave(PocketLog* j,uint32_t seq,uint32_t frame,void* data,bool write) {
    char path[96];
    snprintf(path,sizeof(path),POCKET_WAVES "/%08lx_%08lx.bin",(unsigned long)j->generation,(unsigned long)seq);
    if(!storage_file_open(j->file,path,write?FSAM_WRITE:FSAM_READ,
        write?(frame==0?FSOM_CREATE_ALWAYS:FSOM_OPEN_EXISTING):FSOM_OPEN_EXISTING)) return false;
    bool ok=storage_file_seek(j->file,frame*100,true);
    if(ok && write) ok=storage_file_write(j->file,data,100)==100 && storage_file_sync(j->file);
    else if(ok) ok=storage_file_read(j->file,data,100)==100;
    storage_file_close(j->file);
    return ok;
}
static bool pocket_flush(PocketLog* j) {
    if(!j->pending) return !j->failed;
    j->event.kind = j->named;
    if(j->saved_frames && !j->incomplete) j->event.kind=1+j->saved_frames;
    j->saved_frames=0;
    j->incomplete=false;
    bool ok = storage_file_open(j->file,POCKET_LOG_PATH,FSAM_READ_WRITE,FSOM_OPEN_EXISTING) &&
        storage_file_seek(j->file,4 + j->count * sizeof(PocketEntry),true) &&
        storage_file_write(j->file,&j->event,sizeof(PocketEntry)) == sizeof(PocketEntry) && storage_file_sync(j->file);
    if(storage_file_is_open(j->file)) storage_file_close(j->file);
    j->pending = false;
    if(ok) j->count++;
    else j->failed = true;
    return ok;
}
