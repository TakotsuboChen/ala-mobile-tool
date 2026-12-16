#!/usr/bin/env python3
"""
Compiles Ala Mobile 10-PU F1 Soundbank Container (`f1_pu_banks.aeng`, AENG v4 / FGR4).

All 10 Power Units execute as faithful FMOD Studio graphs via the unified native C runtime:
  2023 Ground Effect (PU 0..4, hahmad F1 25 cockpit banks, FMT 0x92, zero-transcode FSB5 Vorbis):
    0: Mercedes FW47   (Williams FW47 Centered -> Mercedes / AstonMartin / Williams)
    1: Ferrari SF-25   (Ferrari SF25 + wind bass 70% + turbo 70% -> Ferrari / Haas / AlfaRomeo)
    2: Honda RB21      (Red Bull RB21 turbo 70% + transmission 35% -> RedBull / AlphaTauri)
    3: McLaren MCL39   (McLaren MCL39 Centered -> McLaren)
    4: Renault A525    (Alpine A525 Centered -> Alpine)
  2026 Active Aero (PU 5..9, VRC Formula Alpha 2026 FMT 0x50, Vorbis -q 8):
    5: Mercedes W17    (engine_int + turbo + backfire_int)
    6: Ferrari SF-26   (engine_int + turbo + backfire_int)
    7: Red Bull RB22   (engine_int + turbo + backfire_int)
    8: Honda AMR26     (engine_int + turbo + backfire_int)
    9: Audi R26        (engine_int + turbo + backfire_int)

Dependencies: Python >= 3.10 stdlib + numpy + ffmpeg CLI (no scipy / soundfile required).
"""

from __future__ import annotations

import argparse
import math
import os
import struct
import subprocess
import sys
import uuid
import zipfile
import zlib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np

SAMPLE_RATE = 48000
AENG_MAGIC = b"AENG"
AENG_VERSION = 4
FGR4_MAGIC = b"FGR4"
FGR4_VERSION = 1

PU_FLAG_F125_GRAPH = 1 << 0
PU_FLAG_FA26_SEEK = 1 << 1

EXT_RPMS = 0
EXT_THROTTLE = 1
EXT_GEAR = 2
EXT_SPEED_KMH = 3
EXT_BOOST = 4
EXT_STANDSTILL_GEAR_TRIG = 5
EXT_DOWNSHIFT_TRIG = 6
EXT_INTERNAL = 0xFFFFFFFF

COND_MAX_EXCL = 0x80000000
COND_PARAM_MASK = 0x7FFFFFFF

MIX_STEREO = 0
MIX_CENTERED_LR = 1

PID_VOL_DB = 0
PID_PITCH_OCT2 = 1
PID_FADE_LIN = 4
PID_EQ_FREQ_OCT = 1001
PID_EQ_GAIN_DB = 1003
PID_EQ2_FREQ_OCT = 1005
PID_EQ2_GAIN_DB = 1007

WAIT_STANDALONE = 1 << 0
WAIT_STANDSTILL_GEAR = 1 << 1
WAIT_ALWAYS_ON = 1 << 2

MUIT_STANDSTILL_GEAR = 1 << 0
MUIT_DOWNSHIFT_THUMP = 1 << 1

CODEC_FSB5_VORBIS = 1
CODEC_OGG_VORBIS = 2
SUB_FLAG_PRELOAD = 1 << 0

FSB5_FREQ_TABLE = (4000, 8000, 11000, 11025, 16000, 22050, 24000, 32000, 44100, 48000, 96000)

EXT_PARAM_MAP_092 = {
    "rpms": EXT_RPMS,
    "throttle": EXT_THROTTLE,
    "gear": EXT_GEAR,
    "speed": EXT_SPEED_KMH,
}


def rd_uuid(buf: bytes, off: int = 0) -> uuid.UUID:
    return uuid.UUID(bytes_le=buf[off : off + 16])


@dataclass
class FsbSubsong:
    idx: int
    name: str
    freq: int
    channels: int
    samples: int
    vorbis_crc32: int
    has_loop: bool
    mode: int
    data: bytes


def parse_fsb5(raw: bytes) -> tuple[int, list[FsbSubsong]]:
    pos = raw.find(b"FSB5")
    if pos < 0:
        raise ValueError("FSB5 header not found in bank")
    ver, n_samp, sh_sz, name_sz, data_sz, mode = struct.unpack_from("<6I", raw, pos + 4)
    hdr_len = 64 if ver == 0 else 60
    shdr = raw[pos + hdr_len : pos + hdr_len + sh_sz]
    names = raw[pos + hdr_len + sh_sz : pos + hdr_len + sh_sz + name_sz]
    data_base = pos + hdr_len + sh_sz + name_sz

    subs_meta = []
    sp = 0
    for i in range(n_samp):
        desc = struct.unpack_from("<Q", shdr, sp)[0]
        sp += 8
        extra = bool(desc & 1)
        fidx = (desc >> 1) & 0xF
        freq = FSB5_FREQ_TABLE[fidx] if fidx <= 10 else 48000
        ch = 2 if ((desc >> 5) & 1) else 1
        doff = ((desc >> 6) & 0xFFFFFFF) << 4
        scnt = desc >> 34
        crc = 0
        has_loop = False
        while extra and sp + 4 <= len(shdr):
            ck = struct.unpack_from("<I", shdr, sp)[0]
            sp += 4
            extra = bool(ck & 1)
            csz = (ck >> 1) & 0xFFFFFF
            ctp = (ck >> 25) & 0x7F
            if ctp == 0x01 and csz >= 1:
                ch = shdr[sp]
            elif ctp == 0x02 and csz >= 4:
                freq = struct.unpack_from("<I", shdr, sp)[0]
            elif ctp == 0x03 and csz >= 8:
                has_loop = True
            elif ctp == 0x0B and csz >= 4:
                crc = struct.unpack_from("<I", shdr, sp)[0]
            elif ctp == 0x0E and csz >= 4:
                layers = struct.unpack_from("<I", shdr, sp)[0]
                if 1 <= layers <= 8:
                    ch *= layers
            sp += csz
        nm = ""
        if name_sz >= n_samp * 4:
            noff = struct.unpack_from("<I", names, i * 4)[0]
            if noff < name_sz:
                end0 = names.find(b"\x00", noff)
                nm = names[noff : end0 if end0 >= 0 else name_sz].decode("utf-8", "ignore")
        subs_meta.append((i, nm, freq, ch, doff, scnt, crc, has_loop))

    out: list[FsbSubsong] = []
    for i in range(n_samp):
        idx, nm, freq, ch, doff, scnt, crc, has_loop = subs_meta[i]
        nxt = data_sz
        for j in range(i + 1, n_samp):
            other_off = subs_meta[j][4]
            if doff < other_off < nxt:
                nxt = other_off
        payload = raw[data_base + doff : data_base + nxt]
        out.append(FsbSubsong(idx, nm, freq, ch, scnt, crc, has_loop, mode, payload))
    return mode, out


def parse_guids_txt(text: str) -> dict[uuid.UUID, str]:
    out: dict[uuid.UUID, str] = {}
    for line in text.splitlines():
        parts = line.strip().split(None, 1)
        if len(parts) == 2 and parts[0].startswith("{"):
            out[uuid.UUID(parts[0].strip("{}"))] = parts[1].strip()
    return out


def walk_riff_chunks(raw: bytes):
    """Yields (chunk_id, list_type_or_none, body_bytes, stack_tuple)."""
    def _walk(off: int, end: int, stack: tuple[bytes, ...]):
        q = off
        while q + 8 <= end:
            cid = raw[q : q + 4]
            sz = struct.unpack_from("<I", raw, q + 4)[0]
            bs = q + 8
            be = min(end, bs + sz)
            if cid in (b"RIFF", b"LIST"):
                lt = raw[bs : bs + 4]
                yield (cid, lt, raw[bs + 4 : be], stack + (lt,))
                yield from _walk(bs + 4, be, stack + (lt,))
            else:
                yield (cid, None, raw[bs:be], stack)
            q = bs + ((sz + 1) & ~1)

    yield from _walk(0, len(raw), ())


def parse_pmef(buf: bytes) -> list[tuple[str, object]]:
    if len(buf) < 4:
        return []
    cnt = struct.unpack_from("<I", buf, 0)[0]
    pos = 4
    out: list[tuple[str, object]] = []
    for _ in range(cnt):
        if pos + 4 > len(buf):
            break
        pt = struct.unpack_from("<I", buf, pos)[0]
        pos += 4
        if pt == 0 and pos + 4 <= len(buf):
            out.append(("f", struct.unpack_from("<f", buf, pos)[0]))
            pos += 4
        elif pt == 1 and pos + 4 <= len(buf):
            out.append(("i", struct.unpack_from("<i", buf, pos)[0]))
            pos += 4
        elif pt == 2 and pos + 1 <= len(buf):
            out.append(("b", buf[pos]))
            pos += 1
        elif pt == 3 and pos + 4 <= len(buf):
            dl = struct.unpack_from("<I", buf, pos)[0]
            pos += 4
            out.append(("d", buf[pos : pos + dl]))
            pos += dl
        else:
            break
    return out


@dataclass
class Fgr4Builder:
    """Packs one self-contained FGR4 blob with dense verified indices."""
    pu_id: int
    label: str
    pu_flags: int
    master_gain: float
    rpm_smooth_tau_s: float
    idle_rpm: float
    limit_rpm: float

    params: list[tuple[int, float, float, float, float, float, int]] = field(default_factory=list)
    buses: list[tuple[int, float, int, float, float, int, int, float, float]] = field(default_factory=list)
    curve_pts: list[tuple[float, float]] = field(default_factory=list)
    ctrls: list[tuple[int, int, int, int, int]] = field(default_factory=list)
    conds: list[tuple[int, float, float]] = field(default_factory=list)
    cmds: list[tuple[int, float, int, int]] = field(default_factory=list)
    waits: list[tuple[int, int, int, float, float, int, float, float, float, int, int, int, int, int]] = field(default_factory=list)
    muits: list[tuple[int, int, float, int, int, int, int, int, int, int]] = field(default_factory=list)
    muit_children: list[int] = field(default_factory=list)
    subsongs: list[tuple[int, int, int, int, int, int, bytes]] = field(default_factory=list)

    def add_curve(self, pts: list[tuple[float, float]]) -> tuple[int, int]:
        st = len(self.curve_pts)
        self.curve_pts.extend(pts)
        return st, len(pts)

    def add_conds(self, cond_list: list[tuple[int, float, float]]) -> tuple[int, int]:
        st = len(self.conds)
        self.conds.extend(cond_list)
        return st, len(cond_list)

    def add_ctrls(self, ctrl_list: list[tuple[int, int, list[tuple[float, float]], int]]) -> tuple[int, int]:
        st = len(self.ctrls)
        for param_idx, pid, pts, flags in ctrl_list:
            p_st, p_cnt = self.add_curve(pts)
            self.ctrls.append((param_idx, pid, p_st, p_cnt, flags))
        return st, len(ctrl_list)

    def pack_blob(self) -> bytes:
        hdr_size = 96
        t_param = b"".join(struct.pack("<I5fI", *p) for p in self.params)
        t_bus = b"".join(struct.pack("<ifIffIIff", *b) for b in self.buses)
        t_pt = b"".join(struct.pack("<ff", x, y) for x, y in self.curve_pts)
        t_ctrl = b"".join(struct.pack("<5I", *c) for c in self.ctrls)
        t_cond = b"".join(struct.pack("<Iff", *c) for c in self.conds)
        t_cmd = b"".join(struct.pack("<IfII", *c) for c in self.cmds)
        t_wait = b"".join(struct.pack("<IIiffifffIIIII", *w) for w in self.waits)
        t_muit = b"".join(struct.pack("<IifIIIIIII", *m) for m in self.muits)
        t_mchild = struct.pack(f"<{len(self.muit_children)}H", *self.muit_children) if self.muit_children else b""
        if len(t_mchild) % 4 != 0:
            t_mchild += b"\x00" * (4 - (len(t_mchild) % 4))

        sub_tbl_size = len(self.subsongs) * 28
        off = hdr_size
        off_param = off; off += len(t_param)
        off_bus = off; off += len(t_bus)
        off_pt = off; off += len(t_pt)
        off_ctrl = off; off += len(t_ctrl)
        off_cond = off; off += len(t_cond)
        off_cmd = off; off += len(t_cmd)
        off_wait = off; off += len(t_wait)
        off_muit = off; off += len(t_muit)
        off_mchild = off; off += len(t_mchild)
        off_sub = off; off += sub_tbl_size

        data_off = (off + 15) & ~15
        pad_before_data = b"\x00" * (data_off - off)

        t_sub = bytearray()
        audio_chunks = []
        cur = data_off
        for codec, sr, ch, flags, samples, crc32, payload in self.subsongs:
            t_sub.extend(struct.pack("<IIHHIIII", codec, sr, ch, flags, samples, crc32, cur, len(payload)))
            pad = (-len(payload)) & 15
            audio_chunks.append(payload + (b"\x00" * pad))
            cur += len(payload) + pad

        hdr = struct.pack(
            "<4sI20III",
            FGR4_MAGIC,
            FGR4_VERSION,
            len(self.params), off_param,
            len(self.buses), off_bus,
            len(self.curve_pts), off_pt,
            len(self.ctrls), off_ctrl,
            len(self.conds), off_cond,
            len(self.cmds), off_cmd,
            len(self.waits), off_wait,
            len(self.muits), off_muit,
            len(self.muit_children), off_mchild,
            len(self.subsongs), off_sub,
            0, 0,
        )
        assert len(hdr) == hdr_size
        return b"".join([
            hdr,
            t_param, t_bus, t_pt, t_ctrl, t_cond, t_cmd, t_wait, t_muit, t_mchild,
            bytes(t_sub), pad_before_data, *audio_chunks,
        ])


def compile_f125_pu(
    pu_id: int,
    label: str,
    zip_path: Path,
    bank_suffix: str,
    centered_folder: bool,
    event_mix: dict[str, tuple[float, int]],
    master_gain: float,
    known_crcs: set[int],
) -> Fgr4Builder:
    """
    Compiles an F1 25 FMT 0x92 bank cleanly into FGR4 without transcoding Vorbis frames.
    event_mix maps short event name ('turbo', 'wind', 'transmission', 'gear_int') -> (gain, mix_mode).
    """
    with zipfile.ZipFile(zip_path) as zf:
        cands = [n for n in zf.namelist() if n.endswith(bank_suffix)]
        if centered_folder:
            bank_entry = next((n for n in cands if "centered" in n.lower()), cands[0])
        else:
            bank_entry = cands[0]
        g_dir = bank_entry.rsplit("/", 1)[0] if "/" in bank_entry else ""
        guid_cands = [n for n in zf.namelist() if n.endswith("GUIDs.txt") and (not g_dir or n.startswith(g_dir + "/"))]
        if not guid_cands:
            guid_cands = [n for n in zf.namelist() if n.endswith("GUIDs.txt")]
        raw = zf.read(bank_entry)
        gname = parse_guids_txt(zf.read(guid_cands[0]).decode("utf-8", "ignore"))

    mode, fsb_subs = parse_fsb5(raw)
    if mode != 15:
        raise RuntimeError(f"{label}: expected FSB5 mode=15 (Vorbis), got {mode}")
    for s in fsb_subs:
        if s.vorbis_crc32 not in known_crcs:
            raise RuntimeError(f"{label}: subsong[{s.idx}] missing Vorbis setup CRC 0x{s.vorbis_crc32:08X}")

    # Pass 1: collect all raw RIFF nodes
    parms_raw: dict[uuid.UUID, tuple[str, float, float, float]] = {}
    pmlos_raw: list[tuple[bytes, bytes | None]] = []
    curvs_raw: dict[uuid.UUID, list[tuple[float, float]]] = {}
    ctrls_raw: dict[uuid.UUID, tuple[uuid.UUID, uuid.UUID, int]] = {}
    beffs_raw: dict[uuid.UUID, tuple[int, list, list[tuple[int, uuid.UUID]]]] = {}
    buses_raw: dict[uuid.UUID, tuple[str, uuid.UUID | None, float, list[uuid.UUID]]] = {}
    evnts_raw: dict[uuid.UUID, bytes] = {}
    wav_map: dict[uuid.UUID, int] = {}
    waits_raw: dict[uuid.UUID, tuple[uuid.UUID, bytes]] = {}
    muits_raw: dict[uuid.UUID, tuple[bytes, bytes, bytes | None]] = {}
    cmdis_raw: list[tuple[bytes, bytes]] = []
    modbs_raw: list[bytes] = []

    p = raw.find(b"LIST")
    # Walk full RIFF tree
    for cid, lt, body, stack in walk_riff_chunks(raw):
        if lt is not None:
            if lt == b"PMLO":
                pb = ct = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"PMLB":
                        pb = sb
                    elif sc == b"CTRO":
                        ct = sb
                if pb:
                    pmlos_raw.append((pb, ct))
            elif lt == b"BEFF":
                bg = None
                et = -1
                pm: list = []
                props: list[tuple[int, uuid.UUID]] = []
                for sc, slt, sb, _ in walk_riff_chunks(body):
                    if sc == b"BEFB" and len(sb) >= 20:
                        bg = rd_uuid(sb, 0)
                        et = struct.unpack_from("<I", sb, 16)[0]
                    elif sc == b"PMEF":
                        pm = parse_pmef(sb)
                    elif sc == b"PROP" and len(sb) >= 46:
                        pid_p = struct.unpack_from("<I", sb, 0)[0]
                        cg = rd_uuid(sb, 28)
                        props.append((pid_p, cg))
                if bg is not None:
                    beffs_raw[bg] = (et, pm, props)
            elif lt in (b"GBUS", b"MBUS"):
                bg = None
                par = None
                bc = b""
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc in (b"GBSB", b"MBSB") and len(sb) >= 16:
                        bg = rd_uuid(sb, 0)
                        if len(sb) >= 34:
                            par = rd_uuid(sb, 18)
                    elif sc == b"BUS ":
                        bc = sb
                if bg is not None:
                    vol_db = 0.0
                    mk = bc.find(b"\xff\xff\xff\x7f")
                    if mk >= 10:
                        cand_db = struct.unpack_from("<f", bc, mk - 10)[0]
                        if math.isfinite(cand_db) and -80.0 <= cand_db <= 24.0:
                            vol_db = cand_db
                    # Extract referenced BEFF GUIDs inside BUS chunk
                    effs: list[uuid.UUID] = []
                    for o in range(0, len(bc) - 15):
                        cg = rd_uuid(bc, o)
                        if cg in beffs_raw or len(cg.bytes) == 16:
                            effs.append(cg)
                    buses_raw[bg] = (lt.decode(), par, 10.0 ** (vol_db / 20.0), effs)
            elif lt == b"WAIT":
                wb = inst = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"WAIB":
                        wb = sb
                    elif sc == b"INST":
                        inst = sb
                if wb and inst and len(wb) >= 32:
                    waits_raw[rd_uuid(wb, 0)] = (rd_uuid(wb, 16), inst)
            elif lt == b"MUIT":
                mb = inst = pl = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"MUIB":
                        mb = sb
                    elif sc == b"INST":
                        inst = sb
                    elif sc == b"PLST":
                        pl = sb
                if mb and inst:
                    muits_raw[rd_uuid(mb, 0)] = (mb, inst, pl)
            elif lt == b"CMDI":
                cb = inst = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"CMDB":
                        cb = sb
                    elif sc == b"INST":
                        inst = sb
                if cb and inst:
                    cmdis_raw.append((cb, inst))
        else:
            if cid == b"PRMB" and len(body) >= 38:
                g = rd_uuid(body, 0)
                ulen = struct.unpack_from("<H", body, 24)[0]
                nm = body[26 : 26 + ulen].decode("utf-8", "ignore")
                mn, mx, df = struct.unpack_from("<3f", body, 26 + ulen)
                parms_raw[g] = (nm, float(mn), float(mx), float(df))
            elif cid == b"CURV" and len(body) >= 36:
                g = rd_uuid(body, 0)
                pts = [struct.unpack_from("<ff", body, 36 + k * 16) for k in range((len(body) - 36) // 16)]
                curvs_raw[g] = [(float(x), float(y)) for x, y in pts]
            elif cid == b"CTRL" and len(body) >= 52:
                cg = rd_uuid(body, 0)
                tgt = rd_uuid(body, 16)
                cvg = rd_uuid(body, 32)
                pid = struct.unpack_from("<I", body, 48)[0]
                ctrls_raw[cg] = (tgt, cvg, int(pid))
            elif cid == b"WAV " and len(body) >= 24:
                wav_map[rd_uuid(body, 0)] = struct.unpack_from("<H", body, 22)[0]
            elif cid == b"EVTB" and len(body) >= 16:
                evnts_raw[rd_uuid(body, 0)] = body
            elif cid == b"MODB":
                modbs_raw.append(body)

    # Filter BEFF references inside BUS chunks now that all BEFFs have been discovered
    bus_beffs: dict[uuid.UUID, list[uuid.UUID]] = {}
    for bg, (_, _, _, cand_guids) in buses_raw.items():
        bus_beffs[bg] = [cg for cg in cand_guids if cg in beffs_raw]

    # Pass 2: link PMLO -> CTRL param, SEEK modulators, and ADSR modulators
    ctrl_param_guid: dict[uuid.UUID, uuid.UUID] = {}
    for pb, ct in pmlos_raw:
        if len(pb) < 32 or not ct or len(ct) < 4:
            continue
        pg = rd_uuid(pb, 16)
        for o in range(4, len(ct) - 15, 16):
            ctrl_param_guid[rd_uuid(ct, o)] = pg

    param_seek: dict[uuid.UUID, tuple[float, float]] = {}
    wait_adsr: dict[uuid.UUID, tuple[float, float]] = {}
    for mb in modbs_raw:
        tgt = rd_uuid(mb, 18)
        mtype = struct.unpack_from("<I", mb, 34)[0] if len(mb) >= 38 else -1
        if len(mb) == 62 and mtype == 2:
            su, sd = struct.unpack_from("<ff", mb, 54)
            param_seek[tgt] = (float(su), float(sd))
        elif len(mb) == 94 and mtype == 0:
            flts = struct.unpack_from("<11f", mb, 50)
            # flts[3]=attack_ms, flts[6]=release_ms
            wait_adsr[tgt] = (float(flts[3]), float(flts[6]))

    # Resolve event root MBUS -> event short name
    mbus_to_ev: dict[uuid.UUID, str] = {}
    for eg, eb in evnts_raw.items():
        ev_short = gname.get(eg, str(eg)).rsplit("/", 1)[-1]
        for o in range(16, len(eb) - 15):
            cand = rd_uuid(eb, o)
            if cand in buses_raw and buses_raw[cand][0] == "MBUS":
                mbus_to_ev[cand] = ev_short
                break

    def root_bus_of(bg: uuid.UUID | None) -> uuid.UUID | None:
        cur = bg
        seen = set()
        while cur in buses_raw and cur not in seen:
            seen.add(cur)
            par = buses_raw[cur][1]
            if par not in buses_raw:
                return cur
            cur = par
        return cur if cur in buses_raw else None

    def event_of_bus(bg: uuid.UUID | None) -> str:
        rb = root_bus_of(bg)
        return mbus_to_ev.get(rb, "unknown") if rb else "unknown"

    # Build dense parameter table
    bldr = Fgr4Builder(
        pu_id=pu_id,
        label=label,
        pu_flags=PU_FLAG_F125_GRAPH,
        master_gain=master_gain,
        rpm_smooth_tau_s=0.018,
        idle_rpm=3950.0,
        limit_rpm=12800.0,
    )
    parm_idx_map: dict[uuid.UUID, int] = {}
    for pg, (nm, mn, mx, df) in sorted(parms_raw.items(), key=lambda kv: kv[1][0]):
        ext_slot = EXT_PARAM_MAP_092.get(nm, EXT_INTERNAL)
        # Keep FMT 0x92 SeekModulator speeds unscaled; runtime multiplies by (max - min) for F125_GRAPH
        su, sd = param_seek.get(pg, (0.0, 0.0))
        parm_idx_map[pg] = len(bldr.params)
        bldr.params.append((ext_slot, mn, mx, df, su, sd, 0))

    # Map every CTRL GUID -> resolved tuple grouped by target GUID
    target_ctrls: dict[uuid.UUID, list[tuple[int, int, list[tuple[float, float]], int]]] = {}
    for cg, (tgt, cvg, pid) in ctrls_raw.items():
        pg = ctrl_param_guid.get(cg)
        if pg not in parm_idx_map or cvg not in curvs_raw:
            continue
        pidx = parm_idx_map[pg]
        pts = curvs_raw[cvg]
        if tgt in beffs_raw:
            et, _, _ = beffs_raw[tgt]
            if et == 7 and pid == 1000:
                target_ctrls.setdefault(tgt, []).append((pidx, PID_VOL_DB, pts, 0))
            elif et == 36 and pid in (PID_EQ_FREQ_OCT, PID_EQ_GAIN_DB, PID_EQ2_FREQ_OCT, PID_EQ2_GAIN_DB):
                target_ctrls.setdefault(tgt, []).append((pidx, pid, pts, 0))
        else:
            if pid in (PID_VOL_DB, PID_PITCH_OCT2, PID_FADE_LIN):
                target_ctrls.setdefault(tgt, []).append((pidx, pid, pts, 0))

    # Topologically sort all included buses (parent_idx < child_idx)
    included_buses: set[uuid.UUID] = set()
    for bg in buses_raw:
        ev = event_of_bus(bg)
        if ev in event_mix:
            included_buses.add(bg)

    topo_buses: list[uuid.UUID] = []
    visited: set[uuid.UUID] = set()

    def visit_bus(bg: uuid.UUID) -> None:
        if bg in visited or bg not in included_buses:
            return
        par = buses_raw[bg][1]
        if par in included_buses:
            visit_bus(par)
        visited.add(bg)
        topo_buses.append(bg)

    for bg in buses_raw:
        visit_bus(bg)

    bus_idx_map: dict[uuid.UUID, int] = {}
    for bg in topo_buses:
        btype, par, static_g, _ = buses_raw[bg]
        par_idx = bus_idx_map[par] if (par in bus_idx_map) else -1
        ev = event_of_bus(bg)
        ev_gain, ev_mix_mode = event_mix[ev]
        mix_mode = ev_mix_mode if btype == "MBUS" else MIX_STEREO
        mix_l = 0.50 if mix_mode == MIX_CENTERED_LR else 1.0
        mix_r = 0.50 if mix_mode == MIX_CENTERED_LR else 1.0
        if par_idx == -1:
            static_g *= ev_gain

        # Attach direct bus ctrls + BEFF ctrls (fader -> VOL_DB, EQ -> bus EQ)
        b_ctrls = list(target_ctrls.get(bg, []))
        eq_freq_hz = 0.0
        eq_q = 0.0
        for efg in bus_beffs.get(bg, []):
            et, pm, _ = beffs_raw[efg]
            b_ctrls.extend(target_ctrls.get(efg, []))
            if et == 36 and len(pm) >= 4:
                # pm = [eq_type(i), freq(f), q(f), gain(f), ...]
                eq_freq_hz = float(pm[1][1])
                eq_q = float(pm[2][1])
        # Inherit Centered mix on child buses whose root MBUS uses Centered
        rb = root_bus_of(bg)
        if rb in event_mix or (par_idx >= 0 and bldr.buses[par_idx][2] == MIX_CENTERED_LR):
            pass
        if par_idx >= 0 and bldr.buses[par_idx][2] == MIX_CENTERED_LR:
            mix_mode = MIX_CENTERED_LR
            mix_l, mix_r = 0.50, 0.50

        c_st, c_cnt = bldr.add_ctrls(b_ctrls)
        bus_idx_map[bg] = len(bldr.buses)
        bldr.buses.append((par_idx, static_g, mix_mode, mix_l, mix_r, c_st, c_cnt, eq_freq_hz, eq_q))

    def parse_inst_conds(inst: bytes) -> list[tuple[int, float, float]]:
        out: list[tuple[int, float, float]] = []
        pos = 130
        while pos + 4 <= len(inst):
            tok = struct.unpack_from("<I", inst, pos)[0]
            if tok == 0x11 and pos + 32 <= len(inst):
                pg = rd_uuid(inst, pos + 4)
                cflags = struct.unpack_from("<I", inst, pos + 20)[0]
                mn, mx = struct.unpack_from("<ff", inst, pos + 24)
                if pg in parm_idx_map:
                    pidx_enc = parm_idx_map[pg] | (COND_MAX_EXCL if (cflags & 0x200) else 0)
                    out.append((pidx_enc, float(mn), float(mx)))
                pos += 32
            else:
                pos += 4
        return out

    # CMDI commands (filter to included event buses & valid target params)
    for cb, inst in cmdis_raw:
        if len(cb) < 40:
            continue
        bg = rd_uuid(inst, 86) if len(inst) >= 102 else None
        if bg not in bus_idx_map:
            continue
        tgt_pg = rd_uuid(cb, 20)
        if tgt_pg not in parm_idx_map:
            continue
        val = float(struct.unpack_from("<f", cb, 36)[0])
        conds = parse_inst_conds(inst)
        c_st, c_cnt = bldr.add_conds(conds)
        bldr.cmds.append((parm_idx_map[tgt_pg], val, c_st, c_cnt))

    # Identify MUIT child WAIT GUIDs
    muit_child_waits: dict[uuid.UUID, uuid.UUID] = {}
    for mg, (mb, inst, pl) in muits_raw.items():
        bg = rd_uuid(inst, 86) if len(inst) >= 102 else None
        if bg not in bus_idx_map:
            continue
        if pl and len(pl) >= 12:
            for o in range(12, len(pl) - 15, 20):
                cg = rd_uuid(pl, o)
                if cg in waits_raw:
                    muit_child_waits[cg] = mg

    # Collect & densely pack only referenced FSB5 subsongs
    sub_remap: dict[int, int] = {}
    preloaded_subs: set[int] = set()

    def ensure_sub(orig_sub_idx: int, preload: bool) -> int:
        if orig_sub_idx in sub_remap:
            idx = sub_remap[orig_sub_idx]
            if preload and idx not in preloaded_subs and len(preloaded_subs) < 32:
                preloaded_subs.add(idx)
                c, sr, ch, fl, sc, crc, pl = bldr.subsongs[idx]
                bldr.subsongs[idx] = (c, sr, ch, fl | SUB_FLAG_PRELOAD, sc, crc, pl)
            return idx
        s = fsb_subs[orig_sub_idx]
        idx = len(bldr.subsongs)
        sub_remap[orig_sub_idx] = idx
        use_pre = bool(preload and len(preloaded_subs) < 32)
        if use_pre:
            preloaded_subs.add(idx)
        bldr.subsongs.append((
            CODEC_FSB5_VORBIS,
            s.freq,
            s.channels,
            SUB_FLAG_PRELOAD if use_pre else 0,
            s.samples,
            s.vorbis_crc32,
            s.data,
        ))
        return idx

    wait_idx_map: dict[uuid.UUID, int] = {}
    for wg, (wref, inst) in waits_raw.items():
        if wref not in wav_map:
            continue
        orig_si = wav_map[wref]
        if orig_si < 0 or orig_si >= len(fsb_subs):
            continue
        bg = rd_uuid(inst, 86) if len(inst) >= 102 else None
        is_muit_child = wg in muit_child_waits
        if not is_muit_child and bg not in bus_idx_map:
            continue
        if is_muit_child:
            mg = muit_child_waits[wg]
            m_bg = rd_uuid(muits_raw[mg][1], 86)
            if m_bg not in bus_idx_map:
                continue
            b_idx = bus_idx_map[m_bg]
            ev_nm = event_of_bus(m_bg)
        else:
            b_idx = bus_idx_map[bg]
            ev_nm = event_of_bus(bg)

        loop_cnt = struct.unpack_from("<i", inst, 24)[0]
        base_vol_db = float(struct.unpack_from("<f", inst, 16)[0])
        base_pitch = float(struct.unpack_from("<f", inst, 20)[0])
        conds = parse_inst_conds(inst)
        w_ctrls = list(target_ctrls.get(wg, []))
        att_ms, rel_ms = wait_adsr.get(wg, (5.0, 20.0))

        # Preload wind stems plus up to 32 idle & steady rpms looping stems
        rpms_bounds = [(mn, mx) for pidx, mn, mx in conds if bldr.params[pidx & COND_PARAM_MASK][0] == EXT_RPMS]
        is_idle_or_narrow_rpm = False
        if not is_muit_child and loop_cnt < 0:
            if rpms_bounds:
                mn = max(lo for lo, _ in rpms_bounds)
                mx = min(hi for _, hi in rpms_bounds)
                span = mx - mn
                if mn <= 4600.0 <= mx and span < 4500.0:
                    is_idle_or_narrow_rpm = True
                elif 0.0 < span <= 2600.0 and any(
                    mn <= tgt <= mx for tgt in (4000.0, 5500.0, 7000.0, 8500.0, 10000.0, 11500.0)
                ):
                    is_idle_or_narrow_rpm = True
                elif span >= 15000.0:
                    # Wait gated primarily by FADE_LIN/VOL_DB curves (e.g. RB21): check idle..launch <=8500 RPM
                    for cpidx, pid, pts, _ in w_ctrls:
                        if bldr.params[cpidx][0] == EXT_RPMS and len(pts) >= 2:
                            if pid == PID_FADE_LIN and any(px <= 8500.0 and py > 0.05 for px, py in pts):
                                is_idle_or_narrow_rpm = True
                                break
                            if pid == PID_VOL_DB and any(px <= 8500.0 and py > -20.0 for px, py in pts):
                                is_idle_or_narrow_rpm = True
                                break
            elif any(bldr.params[pidx][0] == EXT_RPMS and pid == PID_FADE_LIN for pidx, pid, _, _ in w_ctrls):
                is_idle_or_narrow_rpm = True
        preload = (ev_nm == "wind") or is_idle_or_narrow_rpm
        sub_i = ensure_sub(orig_si, preload=preload)

        w_flags = 0 if is_muit_child else WAIT_STANDALONE
        if ev_nm == "gear_int":
            w_flags |= WAIT_STANDSTILL_GEAR
        elif not is_muit_child and not conds:
            w_flags |= WAIT_ALWAYS_ON

        c_st, c_cnt = bldr.add_conds(conds)
        ct_st, ct_cnt = bldr.add_ctrls(w_ctrls)
        wait_idx_map[wg] = len(bldr.waits)
        bldr.waits.append((
            sub_i, b_idx, loop_cnt, base_vol_db, base_pitch,
            -1, 0.0, att_ms, rel_ms, c_st, c_cnt, ct_st, ct_cnt, w_flags,
        ))

    # Build MUIT table
    for mg, (mb, inst, pl) in muits_raw.items():
        bg = rd_uuid(inst, 86) if len(inst) >= 102 else None
        if bg not in bus_idx_map:
            continue
        ev_nm = event_of_bus(bg)
        b_idx = bus_idx_map[bg]
        loop_cnt = struct.unpack_from("<i", inst, 24)[0]
        base_vol_db = float(struct.unpack_from("<f", inst, 16)[0])
        conds = parse_inst_conds(inst)
        m_ctrls = list(target_ctrls.get(mg, []))
        child_indices: list[int] = []
        if pl and len(pl) >= 12:
            for o in range(12, len(pl) - 15, 20):
                cg = rd_uuid(pl, o)
                if cg in wait_idx_map:
                    child_indices.append(wait_idx_map[cg])
        if not child_indices:
            continue
        m_flags = MUIT_STANDSTILL_GEAR if ev_nm == "gear_int" else 0
        c_st, c_cnt = bldr.add_conds(conds)
        ct_st, ct_cnt = bldr.add_ctrls(m_ctrls)
        ch_st = len(bldr.muit_children)
        bldr.muit_children.extend(child_indices)
        bldr.muits.append((
            b_idx, loop_cnt, base_vol_db, c_st, c_cnt, ct_st, ct_cnt, ch_st, len(child_indices), m_flags,
        ))

    return bldr


def make_seamless_loop_slice_and_encode_vorbis(
    raw_bytes: bytes, src_sr: int, channels: int, q: float = 8.0,
) -> tuple[bytes, int]:
    """
    Decodes uncompressed FA26 PCM16 bytes, trims constant-RPM >16s tracks (upshift/downshift)
    into a clean 10.0s crossfaded loop, and encodes to 48 kHz Ogg Vorbis via ffmpeg.
    """
    pcm = np.frombuffer(raw_bytes, dtype="<i2")
    if channels == 2:
        n_frames = len(pcm) // 2
        pcm = pcm[: n_frames * 2].reshape(n_frames, 2)
    else:
        n_frames = len(pcm)
    dur_s = n_frames / float(src_sr)

    if dur_s > 16.0:
        target_n = int(10.0 * src_sr)
        xf = int(0.045 * src_sr)
        start = min(int(4.0 * src_sr), max(0, (n_frames - target_n - xf) // 2))
        seg = pcm[start : start + target_n + xf].astype(np.float64)
        ang = np.linspace(0.0, math.pi * 0.5, xf, dtype=np.float64)
        if channels == 2:
            ang = ang[:, None]
        out = seg[:target_n].copy()
        out[:xf] = seg[:xf] * np.sin(ang) + seg[target_n : target_n + xf] * np.cos(ang)
        pcm = np.clip(np.round(out), -32768, 32767).astype("<i2")

    out_frames_48k = int(round(pcm.shape[0] * (float(SAMPLE_RATE) / float(src_sr))))
    cmd = [
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
        "-f", "s16le", "-ar", str(src_sr), "-ac", str(channels), "-i", "pipe:0",
        "-af", f"aresample={SAMPLE_RATE}:resampler=soxr",
        "-c:a", "libvorbis", "-q:a", str(q), "-f", "ogg", "pipe:1",
    ]
    proc = subprocess.run(cmd, input=pcm.tobytes(), capture_output=True, check=True)
    return proc.stdout, out_frames_48k


def bake_fmod_curve(raw_pts: list[tuple[float, float, float, int]], steps: int = 24) -> list[tuple[float, float]]:
    """Evaluates FMOD Studio FMT 0x50 curveShape tension into dense piecewise-linear curve points."""
    if not raw_pts:
        return []
    if len(raw_pts) == 1:
        return [(float(raw_pts[0][0]), float(raw_pts[0][1]))]
    out: list[tuple[float, float]] = []
    for i in range(len(raw_pts) - 1):
        x0, y0, shape, flags = raw_pts[i]
        x1, y1, _, _ = raw_pts[i + 1]
        out.append((float(x0), float(y0)))
        if abs(shape) > 1e-4 and flags == 0 and math.isfinite(shape) and x1 > x0 + 1e-6:
            k = max(-1.0, min(1.0, float(shape))) * 10.0 * math.log(2.0)
            denom = math.expm1(k)
            if abs(denom) > 1e-9:
                dx = x1 - x0
                dy = y1 - y0
                for s_i in range(1, steps):
                    t = s_i / float(steps)
                    u = math.expm1(k * t) / denom
                    out.append((float(x0 + dx * t), float(y0 + dy * u)))
    out.append((float(raw_pts[-1][0]), float(raw_pts[-1][1])))
    return out


def compile_fa26_pu(
    pu_id: int,
    label: str,
    zf: zipfile.ZipFile,
    bank_rel: str,
    guid_rel: str,
    headroom: float,
    vorbis_pool: ThreadPoolExecutor,
) -> Fgr4Builder:
    """
    Compiles a VRC FA26 2026 FMT 0x50 bank accurately into FGR4 with Vorbis -q 8 audio:
      - engine_int (rpms PMLB windows + pid=4 fade curves + throttle ON/OFF bus curves + redline)
      - turbo (WAIT turbo + boost curves)
      - backfire_int (500_backfire3..7 MUIT @ -8.5 dB, 0.14 max gain, downshift thump only)
      - ZERO foreign layers (no RB21 trans, no synthetic MGU-K, no suspension flutter_4)
    """
    raw = zf.read(bank_rel)
    gname = parse_guids_txt(zf.read(guid_rel).decode("utf-8", "ignore"))
    mode, fsb_subs = parse_fsb5(raw)
    if mode != 2:
        raise RuntimeError(f"{label}: expected FA26 FSB5 mode=2 (PCM16), got {mode}")

    parms_raw: dict[uuid.UUID, tuple[str, float, float, float]] = {}
    pmlos: list[tuple[uuid.UUID, uuid.UUID, list[tuple[uuid.UUID, float, float]], list[uuid.UUID]]] = []
    curvs_raw: dict[uuid.UUID, list[tuple[float, float]]] = {}
    ctrls_raw: dict[uuid.UUID, tuple[uuid.UUID, uuid.UUID, uuid.UUID, int]] = {}
    wav_map: dict[uuid.UUID, int] = {}
    waits_raw: dict[uuid.UUID, dict] = {}
    muits_raw: dict[uuid.UUID, dict] = {}
    buses_raw: dict[uuid.UUID, tuple[str, uuid.UUID | None]] = {}
    evnts_raw: dict[uuid.UUID, uuid.UUID] = {}

    for cid, lt, body, _ in walk_riff_chunks(raw):
        if lt is not None:
            if lt == b"PMLO":
                pb = ct = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"PMLB":
                        pb = sb
                    elif sc == b"CTRO":
                        ct = sb
                if pb and len(pb) >= 50:
                    pg = rd_uuid(pb, 16)
                    eg = rd_uuid(pb, 32)
                    ents = []
                    if len(pb) >= 52:
                        _, stride = struct.unpack_from("<HH", pb, 48)
                        if stride >= 24:
                            for k in range((len(pb) - 52) // stride):
                                ok = 52 + k * stride
                                ig = rd_uuid(pb, ok)
                                st, ln = struct.unpack_from("<ff", pb, ok + 16)
                                ents.append((ig, float(st), float(st + ln)))
                    cgs = []
                    if ct and len(ct) >= 4:
                        for k in range((len(ct) - 4) // 16):
                            cgs.append(rd_uuid(ct, 4 + k * 16))
                    pmlos.append((pg, eg, ents, cgs))
            elif lt == b"WAIT":
                wb = inst = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"WAIB":
                        wb = sb
                    elif sc == b"INST":
                        inst = sb
                if wb and inst and len(wb) >= 32 and len(inst) >= 99:
                    waits_raw[rd_uuid(wb, 0)] = {
                        "wav": rd_uuid(wb, 16),
                        "loop": struct.unpack_from("<i", inst, 24)[0],
                        "vol_db": float(struct.unpack_from("<f", inst, 16)[0]),
                        "pitch": float(struct.unpack_from("<f", inst, 20)[0]),
                        "ap_param": rd_uuid(inst, 53),
                        "ap_root": float(struct.unpack_from("<f", inst, 69)[0]),
                        "bus": rd_uuid(inst, 83),
                    }
            elif lt == b"MUIT":
                mb = inst = pl = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc == b"MUIB":
                        mb = sb
                    elif sc == b"INST":
                        inst = sb
                    elif sc == b"PLST":
                        pl = sb
                if mb and inst and len(inst) >= 99:
                    children = []
                    if pl and len(pl) >= 12:
                        for o in range(12, len(pl) - 15, 20):
                            children.append(rd_uuid(pl, o))
                    muits_raw[rd_uuid(mb, 0)] = {
                        "loop": struct.unpack_from("<i", inst, 24)[0],
                        "vol_db": float(struct.unpack_from("<f", inst, 16)[0]),
                        "bus": rd_uuid(inst, 83),
                        "children": children,
                    }
            elif lt in (b"GBUS", b"MBUS"):
                bg = par = None
                for sc, _, sb, _ in walk_riff_chunks(body):
                    if sc in (b"GBSB", b"MBSB") and len(sb) >= 16:
                        bg = rd_uuid(sb, 0)
                        par = rd_uuid(sb, 18) if len(sb) >= 34 else None
                if bg:
                    buses_raw[bg] = (lt.decode(), par)
        else:
            if cid == b"PRMB" and len(body) >= 32:
                g = rd_uuid(body, 0)
                ulen = struct.unpack_from("<H", body, 21)[0]
                nm = body[23 : 23 + ulen].decode("utf-8", "ignore")
                mn, mx, df = struct.unpack_from("<3f", body, 23 + ulen) if 23 + ulen + 12 <= len(body) else (0.0, 1.0, 0.0)
                parms_raw[g] = (nm, float(mn), float(mx), float(df))
            elif cid == b"CURV" and len(body) >= 36:
                raw_pts = [
                    struct.unpack_from("<fffI", body, 36 + k * 16) for k in range((len(body) - 36) // 16)
                ]
                curvs_raw[rd_uuid(body, 0)] = bake_fmod_curve(raw_pts)
            elif cid == b"CTRL" and len(body) >= 68:
                ctrls_raw[rd_uuid(body, 0)] = (
                    rd_uuid(body, 16),
                    rd_uuid(body, 32),
                    rd_uuid(body, 48),
                    struct.unpack_from("<I", body, 64)[0],
                )
            elif cid == b"WAV " and len(body) >= 24:
                wav_map[rd_uuid(body, 0)] = struct.unpack_from("<H", body, 22)[0]
            elif cid == b"EVTB" and len(body) >= 32:
                eg = rd_uuid(body, 0)
                # Locate MBUS GUID inside EVTB
                mb = uuid.UUID(int=0)
                for o in range(16, len(body) - 15):
                    cand = rd_uuid(body, o)
                    if cand in buses_raw and buses_raw[cand][0] == "MBUS":
                        mb = cand
                        break
                evnts_raw[eg] = mb

    # Resolve target events
    def find_ev(suffix: str) -> uuid.UUID:
        return next(eg for eg in evnts_raw if gname.get(eg, "").endswith("/" + suffix))

    ev_eng = find_ev("engine_int")
    ev_turbo = find_ev("turbo")
    ev_bf = find_ev("backfire_int")

    bldr = Fgr4Builder(
        pu_id=pu_id,
        label=label,
        pu_flags=PU_FLAG_FA26_SEEK,
        master_gain=headroom * 1.48,
        rpm_smooth_tau_s=0.0,  # Seek-rate limiting handled dynamically inside engine runtime
        idle_rpm=3950.0,
        limit_rpm=12800.0,
    )

    # Create canonical parameter slots matching TeamEngineSwapper.lua seekSpeed
    P_RPMS = 0; bldr.params.append((EXT_RPMS, 0.0, 20000.0, 4000.0, 30000.0, 26000.0, 0))
    P_THR = 1;  bldr.params.append((EXT_THROTTLE, 0.0, 1.0, 0.0, 6.2, 5.0, 0))
    P_BST = 2;  bldr.params.append((EXT_BOOST, 0.0, 1.0, 0.2, 2.5, 2.0, 0))

    # Map FA26 parameter GUIDs by name -> our canonical indices
    fa_param_map: dict[uuid.UUID, int] = {}
    for pg, (nm, _, _, _) in parms_raw.items():
        if nm == "rpms":
            fa_param_map[pg] = P_RPMS
        elif nm == "throttle":
            fa_param_map[pg] = P_THR
        elif nm == "boost":
            fa_param_map[pg] = P_BST

    # Group controllers for included events
    eng_rpm_ents: list[tuple[uuid.UUID, float, float]] = []
    eng_fades: dict[uuid.UUID, list[list[tuple[float, float]]]] = {}
    bus_vol_ctrls: dict[uuid.UUID, list[tuple[int, int, list[tuple[float, float]], int]]] = {}
    wait_extra_ctrls: dict[uuid.UUID, list[tuple[int, int, list[tuple[float, float]], int]]] = {}

    for pg, eg, ents, cgs in pmlos:
        if eg not in (ev_eng, ev_turbo, ev_bf):
            continue
        pnm = parms_raw.get(pg, ("", 0, 0, 0))[0]
        if eg == ev_eng and pnm == "rpms":
            eng_rpm_ents = ents
        for cg in cgs:
            if cg not in ctrls_raw:
                continue
            tgt, cpg, cvg, pid = ctrls_raw[cg]
            if cvg not in curvs_raw:
                continue
            pidx = fa_param_map.get(cpg)
            if pidx is None:
                continue
            pts = curvs_raw[cvg]
            if pid == PID_FADE_LIN:
                eng_fades.setdefault(tgt, []).append(pts)
            elif pid in (PID_VOL_DB, PID_PITCH_OCT2):
                if tgt in buses_raw:
                    bus_vol_ctrls.setdefault(tgt, []).append((pidx, pid, pts, 0))
                else:
                    wait_extra_ctrls.setdefault(tgt, []).append((pidx, pid, pts, 0))

    # Build buses: root buses for engine_int, turbo, backfire_int + their child GBUSes
    mb_eng = evnts_raw[ev_eng]
    mb_turbo = evnts_raw[ev_turbo]
    mb_bf = evnts_raw[ev_bf]

    # Classify child buses of engine_int/turbo/backfire_int
    bus_idx_map: dict[uuid.UUID, int] = {}

    def add_fa_bus(bg: uuid.UUID, parent_idx: int, static_g: float) -> int:
        if bg in bus_idx_map:
            return bus_idx_map[bg]
        c_st, c_cnt = bldr.add_ctrls(bus_vol_ctrls.get(bg, []))
        idx = len(bldr.buses)
        bus_idx_map[bg] = idx
        bldr.buses.append((parent_idx, static_g, MIX_STEREO, 1.0, 1.0, c_st, c_cnt, 0.0, 0.0))
        return idx

    # MBUS static gains match TeamEngineSwapper.lua headroom parity
    # engine_int ON curve reaches +0.39 dB and OFF reaches -0.17 dB; apply 1.43 linear at engine root MBUS
    idx_mb_eng = add_fa_bus(mb_eng, -1, 1.0)
    idx_mb_turbo = add_fa_bus(mb_turbo, -1, 0.42)
    idx_mb_bf = add_fa_bus(mb_bf, -1, 0.14)

    for bg, (bt, par) in buses_raw.items():
        if bg in bus_idx_map:
            continue
        if par == mb_eng:
            # ON vs OFF child GBUS: ON curve rises with throttle (end > start), OFF falls
            b_ctrls = bus_vol_ctrls.get(bg, [])
            is_on_bus = any(pts[-1][1] > pts[0][1] for _, pid, pts, _ in b_ctrls if pid == PID_VOL_DB and len(pts) >= 2)
            add_fa_bus(bg, idx_mb_eng, 1.0 if is_on_bus else 0.90)
        elif par == mb_turbo:
            add_fa_bus(bg, idx_mb_turbo, 1.0)
        elif par == mb_bf:
            add_fa_bus(bg, idx_mb_bf, 1.0)

    # Identify all referenced subsongs to encode in parallel
    needed_subs: dict[int, FsbSubsong] = {}
    for ig, _, _ in eng_rpm_ents:
        w = waits_raw.get(ig)
        if w and w["wav"] in wav_map:
            si = wav_map[w["wav"]]
            needed_subs[si] = fsb_subs[si]
    for wg, w in waits_raw.items():
        if w["bus"] in bus_idx_map and w["wav"] in wav_map:
            si = wav_map[w["wav"]]
            needed_subs[si] = fsb_subs[si]
    bf_muit_guid = None
    for mg, m in muits_raw.items():
        if m["bus"] in bus_idx_map:
            bf_muit_guid = mg
            for cwg in m["children"]:
                cw = waits_raw.get(cwg)
                if cw and cw["wav"] in wav_map:
                    si = wav_map[cw["wav"]]
                    needed_subs[si] = fsb_subs[si]

    # Parallel encode via ffmpeg to compact Ogg Vorbis q=8
    ordered_sis = sorted(needed_subs.keys())
    futures = {
        si: vorbis_pool.submit(
            make_seamless_loop_slice_and_encode_vorbis,
            needed_subs[si].data, needed_subs[si].freq, needed_subs[si].channels, 8.0,
        )
        for si in ordered_sis
    }
    sub_remap: dict[int, int] = {}
    for si in ordered_sis:
        ogg_bytes, out_frames = futures[si].result()
        sub_remap[si] = len(bldr.subsongs)
        bldr.subsongs.append((
            CODEC_OGG_VORBIS,
            SAMPLE_RATE,
            needed_subs[si].channels,
            0,
            out_frames,
            0,
            ogg_bytes,
        ))

    fa_preloaded: set[int] = set()

    def mark_fa_preload(sub_i: int) -> None:
        if sub_i not in fa_preloaded and len(fa_preloaded) < 28:
            fa_preloaded.add(sub_i)
            c, sr, ch, fl, sc, crc, pl = bldr.subsongs[sub_i]
            bldr.subsongs[sub_i] = (c, sr, ch, fl | SUB_FLAG_PRELOAD, sc, crc, pl)

    # Add engine_int WAITs from PMLB windows
    for ig, st, en in eng_rpm_ents:
        w = waits_raw.get(ig)
        if not w or w["wav"] not in wav_map or w["bus"] not in bus_idx_map:
            continue
        sub_i = sub_remap[wav_map[w["wav"]]]
        if st <= 7500.0:
            mark_fa_preload(sub_i)
        b_idx = bus_idx_map[w["bus"]]
        conds = [(P_RPMS, float(st), float(en))]
        c_st, c_cnt = bldr.add_conds(conds)
        w_ctrls = [(P_RPMS, PID_FADE_LIN, pts, 0) for pts in eng_fades.get(ig, [])]
        w_ctrls.extend(wait_extra_ctrls.get(ig, []))
        ct_st, ct_cnt = bldr.add_ctrls(w_ctrls)
        ap_pidx = fa_param_map.get(w["ap_param"], -1)
        ap_root = w["ap_root"] if ap_pidx >= 0 and w["ap_root"] > 1.0 else 0.0
        bldr.waits.append((
            sub_i, b_idx, w["loop"], w["vol_db"], w["pitch"],
            ap_pidx, ap_root, 5.0, 25.0, c_st, c_cnt, ct_st, ct_cnt, WAIT_STANDALONE,
        ))

    # Add always-on turbo WAIT (from turbo event bus)
    for wg, w in waits_raw.items():
        if w["wav"] not in wav_map or w["bus"] not in bus_idx_map:
            continue
        rb = buses_raw[w["bus"]][1]
        if w["bus"] == mb_turbo or rb == mb_turbo:
            sub_i = sub_remap[wav_map[w["wav"]]]
            mark_fa_preload(sub_i)
            b_idx = bus_idx_map[w["bus"]]
            w_ctrls = list(wait_extra_ctrls.get(wg, []))
            ct_st, ct_cnt = bldr.add_ctrls(w_ctrls)
            bldr.waits.append((
                sub_i, b_idx, -1, w["vol_db"], w["pitch"],
                -1, 0.0, 10.0, 30.0, 0, 0, ct_st, ct_cnt, WAIT_STANDALONE | WAIT_ALWAYS_ON,
            ))

    # Add backfire_int MUIT + its 5 children
    if bf_muit_guid is not None:
        m = muits_raw[bf_muit_guid]
        b_idx = bus_idx_map[m["bus"]]
        child_indices = []
        for cwg in m["children"]:
            cw = waits_raw.get(cwg)
            if not cw or cw["wav"] not in wav_map:
                continue
            sub_i = sub_remap[wav_map[cw["wav"]]]
            mark_fa_preload(sub_i)
            w_idx = len(bldr.waits)
            bldr.waits.append((
                sub_i, b_idx, 0, cw["vol_db"], cw["pitch"],
                -1, 0.0, 2.0, 12.0, 0, 0, 0, 0, 0,
            ))
            child_indices.append(w_idx)
        if child_indices:
            ch_st = len(bldr.muit_children)
            bldr.muit_children.extend(child_indices)
            bldr.muits.append((
                b_idx, 0, m["vol_db"], 0, 0, 0, 0, ch_st, len(child_indices), MUIT_DOWNSHIFT_THUMP,
            ))

    return bldr


def build_fsb5_vorbis_table(out_path: Path, ref_fsb5_dir: Path) -> set[int]:
    if str(ref_fsb5_dir) not in sys.path:
        sys.path.insert(0, str(ref_fsb5_dir))
    from fsb5 import vorbis_headers

    raw = b"".join(struct.pack("<II", k, len(v)) + v for k, v in sorted(vorbis_headers.lookup.items()))
    comp = zlib.compress(raw, level=9)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    header = struct.pack("<4sII", b"F5VT", len(vorbis_headers.lookup), len(raw))
    out_path.write_bytes(header + comp)
    print(f"Verified & wrote {out_path} ({len(header) + len(comp)} B, {len(vorbis_headers.lookup)} CRCs)")
    return set(vorbis_headers.lookup.keys())


def main() -> None:
    repo_root = Path(__file__).resolve().parents[1]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--downloads-dir", type=Path, default=Path("/mnt/d/Downloads"))
    parser.add_argument("--repo-root", type=Path, default=repo_root)
    parser.add_argument(
        "--out",
        type=Path,
        default=repo_root / "build/v8.1.0-official/v8.1.0-fix2-dec/assets/f1_pu_banks.aeng",
    )
    args = parser.parse_args()

    known_crcs = build_fsb5_vorbis_table(
        args.repo_root / "app/src/main/assets/fsb5_vorbis_setups.zbin",
        args.repo_root / "references/python-fsb5",
    )

    dl = args.downloads_dir
    f125_specs = [
        (
            0, "23_MERCEDES_FW47",
            dl / "Williams_FW47_F1_25_Sound_v1.0.zip", "williams_fw47.bank", True,
            {"turbo": (1.0, MIX_CENTERED_LR), "gear_int": (0.90, MIX_STEREO)},
            2.15,
        ),
        (
            1, "23_FERRARI_SF25",
            dl / "Ferrari_SF25_F1_25_Sound_v1.0.zip", "ferrari_sf25.bank", False,
            {"turbo": (0.70, MIX_STEREO), "wind": (0.70, MIX_STEREO), "gear_int": (0.90, MIX_STEREO)},
            2.10,
        ),
        (
            2, "23_HONDA_RB21",
            dl / "RB21_Honda_F1_25_Sound_v1.0.zip", "redbull_rb21.bank", False,
            {"turbo": (0.70, MIX_STEREO), "transmission": (0.35, MIX_STEREO)},
            2.08,
        ),
        (
            3, "23_MCLAREN_MCL39",
            dl / "McLaren_MCL39_F1_25_Sound_v1.0.zip", "mclaren_mcl39.bank", True,
            {"turbo": (1.0, MIX_CENTERED_LR), "gear_int": (0.80, MIX_STEREO)},
            2.30,
        ),
        (
            4, "23_RENAULT_A525",
            dl / "Alpine_A525_F1_25_Sound_v1.0.zip", "alpine_a525.bank", True,
            {"turbo": (1.0, MIX_CENTERED_LR), "gear_int": (0.90, MIX_STEREO)},
            2.05,
        ),
    ]

    builders: list[Fgr4Builder] = []
    for pu_id, label, zpath, suffix, cfolder, ev_mix, mgain in f125_specs:
        b = compile_f125_pu(pu_id, label, zpath, suffix, cfolder, ev_mix, mgain, known_crcs)
        builders.append(b)
        preload_n = sum(1 for s in b.subsongs if s[3] & SUB_FLAG_PRELOAD)
        print(
            f"PU {pu_id} ({label:18s}): params={len(b.params):2d} buses={len(b.buses):3d} "
            f"cmds={len(b.cmds):3d} waits={len(b.waits):3d} muits={len(b.muits):3d} "
            f"subs={len(b.subsongs):3d} (preload={preload_n:2d})"
        )

    fa26_zip = dl / "VRC_FA26_F1_2026_Team_Audio_Mod_Patcher.zip"
    fa26_prefix = "payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/"
    fa26_specs = [
        (5, "26_MERCEDES_W17", "mercedes/mercedes_w17_f125.bank", "mercedes/GUIDs.txt", 0.42),
        (6, "26_FERRARI_SF26", "ferrari/ferrari_sf26_f125.bank", "ferrari/GUIDs.txt", 0.52),
        (7, "26_REDBULL_RB22", "red_bull/redbull_rb22_f125.bank", "red_bull/GUIDs.txt", 0.53),
        (8, "26_HONDA_AMR26", "aston_martin/aston_martin_amr26_f125.bank", "aston_martin/GUIDs.txt", 0.79),
        (9, "26_AUDI_R26", "audi/audi_r26_f125.bank", "audi/GUIDs.txt", 0.58),
    ]

    with zipfile.ZipFile(fa26_zip) as zf, ThreadPoolExecutor(max_workers=8) as pool:
        for pu_id, label, brel, grel, headroom in fa26_specs:
            b = compile_fa26_pu(pu_id, label, zf, fa26_prefix + brel, fa26_prefix + grel, headroom, pool)
            builders.append(b)
            print(
                f"PU {pu_id} ({label:18s}): params={len(b.params):2d} buses={len(b.buses):2d} "
                f"waits={len(b.waits):2d} muits={len(b.muits):2d} subs={len(b.subsongs):2d} (Vorbis -q8)"
            )

    # Pack AENG v4 container with 16-byte aligned FGR4 PU blobs
    blobs = [b.pack_blob() for b in builders]
    toc_start = 24
    toc_size = len(builders) * 64
    cur_off = (toc_start + toc_size + 15) & ~15

    out_chunks = [
        struct.pack("<4sIIIII", AENG_MAGIC, AENG_VERSION, SAMPLE_RATE, len(builders), 0, 0),
    ]
    toc_bytes = bytearray()
    blob_parts = [b"\x00" * (cur_off - (toc_start + toc_size))]
    for b, blob in zip(builders, blobs):
        lbl_bytes = b.label.encode("ascii", "ignore")[:31]
        lbl_padded = lbl_bytes + b"\x00" * (32 - len(lbl_bytes))
        toc_bytes.extend(struct.pack(
            "<QIIffff32s",
            cur_off, len(blob), b.pu_flags,
            b.master_gain, b.rpm_smooth_tau_s, b.idle_rpm, b.limit_rpm, lbl_padded,
        ))
        pad = (-len(blob)) & 15
        blob_parts.append(blob + (b"\x00" * pad))
        cur_off += len(blob) + pad

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(b"".join(out_chunks) + bytes(toc_bytes) + b"".join(blob_parts))
    mb = args.out.stat().st_size / 1048576.0
    print(f"\nWrote AENG v{AENG_VERSION} (FGR4) -> {args.out}: {mb:.2f} MiB across {len(builders)} PUs.")
    if mb >= 195.0:
        raise RuntimeError(f"AENG size {mb:.2f} MiB exceeds 195 MiB safety ceiling!")


if __name__ == "__main__":
    main()
