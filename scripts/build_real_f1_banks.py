#!/usr/bin/env python3
"""
Builds Ala Mobile real-sampled 10-PU F1 soundbank container (`f1_pu_banks.aeng` v3)
directly from FMOD Studio `.bank` mods + FSB5 Vorbis setup dictionary.

PU Layout (matches native/src/engine_sound_hook.c g_team_profiles[0..20]):
  2023 Ground Effect (0..4, F1 25 cockpit soundbanks, FMT 0x92):
    0: Mercedes FW47      (Williams FW47 Centered -> Mercedes / AstonMartin / Williams)
    1: Ferrari SF-25      (Ferrari SF25 F1 25 -> Ferrari / Haas / AlfaRomeo)
    2: Honda RB21         (RB21 Honda F1 25 -> RedBull / AlphaTauri)
    3: McLaren MCL39      (McLaren MCL39 F1 25 Centered/Split -> McLaren)
    4: Renault A525       (Alpine A525 Centered/Split -> Alpine)
  2026 Active Aero (5..9, VRC Formula Alpha 2026 Team Audio Mod, FMT 0x90):
    5: Mercedes W17       (native int stereo + authentic W17-derived ext)
    6: Ferrari SF-26      (native int stereo + genuine SF-26/VF-26 ext rear)
    7: Red Bull Ford RB22 (native int stereo + genuine VCARB03/RB22 ext rear)
    8: Honda AMR26        (native int stereo + authentic AMR26-derived ext)
    9: Audi R26           (native int stereo + authentic R26-derived ext)
"""

from __future__ import annotations

import argparse
import io
import math
import os
import struct
import subprocess
import sys
import tempfile
import uuid
import zlib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
import soundfile as sf
from scipy import signal

SAMPLE_RATE = 48000
AENG_MAGIC = b"AENG"
AENG_VERSION = 3
OGG_QUALITY = 7.2
DEFAULT_LOOP_TARGET_S = 6.8
DEFAULT_NO_TRIM_S = 8.2

VIEW_EXT = 0
VIEW_INT = 1
VIEW_SHARED = 2

ROLE_ENGINE_ON = 0
ROLE_ENGINE_OFF = 1
ROLE_TRANSMISSION = 2
ROLE_TURBO = 3
ROLE_BOV = 4
ROLE_MGUK = 5
ROLE_GEAR_UP = 6
ROLE_GEAR_DOWN = 7
ROLE_BACKFIRE = 8
ROLE_LIMITER = 9

FLAG_LOOP = 1 << 0
FLAG_FIXED_PITCH = 1 << 1
FLAG_SHARED_ON_OFF = 1 << 2

MAX_BANDS_PER_LAYER = 20
SILENT_RMS_FLOOR = 1.5e-4


def rms(x: np.ndarray) -> float:
    if x.size == 0:
        return 0.0
    return float(np.sqrt(np.mean(np.square(x, dtype=np.float64))))


def apply_biquads(audio: np.ndarray, filters: list[dict], sr: int = SAMPLE_RATE) -> np.ndarray:
    if not filters or audio.size == 0:
        return audio
    y_in = audio.astype(np.float64, copy=True)
    is_stereo = y_in.ndim == 2
    # Warm IIR filter state cyclically from the tail so seamlessly looped clips never click at frame 0
    pad_n = min(y_in.shape[0], 4096)
    y = np.concatenate([y_in[-pad_n:], y_in], axis=0) if pad_n >= 64 else y_in
    for f in filters:
        ft = f["type"]
        f0 = float(f["hz"])
        if f0 <= 5.0 or f0 >= sr * 0.49:
            continue
        w0 = 2.0 * math.pi * f0 / sr
        cw = math.cos(w0)
        sw = math.sin(w0)
        if ft == "highpass":
            q = float(f.get("q", 0.7071))
            al = sw / (2.0 * q)
            b = np.array([(1.0 + cw) * 0.5, -(1.0 + cw), (1.0 + cw) * 0.5])
            a = np.array([1.0 + al, -2.0 * cw, 1.0 - al])
        elif ft == "lowpass":
            q = float(f.get("q", 0.7071))
            al = sw / (2.0 * q)
            b = np.array([(1.0 - cw) * 0.5, 1.0 - cw, (1.0 - cw) * 0.5])
            a = np.array([1.0 + al, -2.0 * cw, 1.0 - al])
        elif ft == "peaking":
            q = float(f.get("q", 1.2))
            gain_db = float(f["db"])
            if abs(gain_db) < 0.05:
                continue
            aa = 10.0 ** (gain_db / 40.0)
            al = sw / (2.0 * q)
            b = np.array([1.0 + al * aa, -2.0 * cw, 1.0 - al * aa])
            a = np.array([1.0 + al / aa, -2.0 * cw, 1.0 - al / aa])
        elif ft == "highshelf":
            gain_db = float(f["db"])
            if abs(gain_db) < 0.05:
                continue
            aa = 10.0 ** (gain_db / 40.0)
            s = float(f.get("q", 0.9))
            al = sw * 0.5 * math.sqrt((aa + 1.0 / aa) * (1.0 / s - 1.0) + 2.0)
            sqa2 = 2.0 * math.sqrt(aa) * al
            b = np.array([
                aa * ((aa + 1.0) + (aa - 1.0) * cw + sqa2),
                -2.0 * aa * ((aa - 1.0) + (aa + 1.0) * cw),
                aa * ((aa + 1.0) + (aa - 1.0) * cw - sqa2),
            ])
            a = np.array([
                (aa + 1.0) - (aa - 1.0) * cw + sqa2,
                2.0 * ((aa - 1.0) - (aa + 1.0) * cw),
                (aa + 1.0) - (aa - 1.0) * cw - sqa2,
            ])
        else:
            continue
        sos = np.concatenate([b / a[0], a / a[0]])[None, :]
        sos[:, 3] = 1.0
        if is_stereo:
            y[:, 0] = signal.sosfilt(sos, y[:, 0])
            y[:, 1] = signal.sosfilt(sos, y[:, 1])
        else:
            y = signal.sosfilt(sos, y)
    if pad_n >= 64:
        y = y[pad_n:]
    return y.astype(np.float32)


def resample_to_48k(audio: np.ndarray, src_sr: int) -> np.ndarray:
    if src_sr == SAMPLE_RATE:
        return audio.astype(np.float32, copy=False)
    g = math.gcd(SAMPLE_RATE, src_sr)
    up, dn = SAMPLE_RATE // g, src_sr // g
    if audio.ndim == 2:
        l = signal.resample_poly(audio[:, 0].astype(np.float64), up, dn)
        r = signal.resample_poly(audio[:, 1].astype(np.float64), up, dn)
        return np.stack([l, r], axis=1).astype(np.float32)
    return signal.resample_poly(audio.astype(np.float64), up, dn).astype(np.float32)


def ensure_mono_or_stereo(audio: np.ndarray) -> np.ndarray:
    if audio.ndim == 1:
        return audio.astype(np.float32, copy=False)
    if audio.shape[1] == 1:
        return audio[:, 0].astype(np.float32, copy=False)
    if audio.shape[1] == 2:
        l_rms = float(np.sqrt(np.mean(audio[:, 0].astype(np.float64) ** 2)))
        r_rms = float(np.sqrt(np.mean(audio[:, 1].astype(np.float64) ** 2)))
        # Rescue single-channel-only exports (e.g. RB21 backfire_ext has L=0, R=0.38!)
        if l_rms < 0.04 * r_rms and r_rms > 1e-5:
            return audio[:, 1].astype(np.float32, copy=False)
        if r_rms < 0.04 * l_rms and l_rms > 1e-5:
            return audio[:, 0].astype(np.float32, copy=False)
        # Collapse pseudo-stereo identical channels to mono to halve Vorbis bitrate cleanly
        diff = np.mean(np.abs(audio[:, 0] - audio[:, 1]))
        if diff < 1e-4:
            return audio[:, 0].astype(np.float32, copy=False)
        return audio.astype(np.float32, copy=False)
    return audio[:, :2].astype(np.float32, copy=False)


def heal_short_loop(audio: np.ndarray, xfade_s: float = 0.042, stabilize_env: bool = True) -> np.ndarray:
    """
    Phase-aligns and crossfades loop wrap seams so short stems never click or thump on repeat,
    and gently evens out slow 250ms macro-level swell inside short (<4s) loops to eliminate ~1s periodic pulsing.
    """
    n = audio.shape[0]
    if n < 256:
        return audio
    out_arr = audio.astype(np.float64, copy=True)

    # Gentle macro-envelope leveling for short (<4.0s) stems that otherwise pulse every loop cycle
    dur_s = n / SAMPLE_RATE
    if stabilize_env and dur_s < 4.0 and dur_s >= 0.45:
        mono_e = out_arr if out_arr.ndim == 1 else 0.5 * (out_arr[:, 0] + out_arr[:, 1])
        b100 = int(0.10 * SAMPLE_RATE)
        nc = n // b100
        if nc >= 4:
            ers = np.array([math.sqrt(float(np.mean(mono_e[k * b100 : (k + 1) * b100] ** 2))) for k in range(nc)])
            if float(np.max(ers)) / (float(np.min(ers)) + 1e-7) > 1.20:
                win = min(int(0.25 * SAMPLE_RATE), max(128, n // 4))
                sq = mono_e * mono_e
                cs = np.concatenate([[0.0], np.cumsum(np.concatenate([sq[-win:], sq, sq[:win]]))])
                mov_rms = np.sqrt(np.maximum(1e-12, (cs[win + win : win + win + n] - cs[:n]) / (2.0 * win)))
                med_e = float(np.median(mov_rms)) + 1e-7
                gain_corr = med_e / np.maximum(mov_rms, med_e * 0.65)
                gain_corr = np.clip(gain_corr, 0.78, 1.32)
                if out_arr.ndim == 2:
                    out_arr *= gain_corr[:, None]
                else:
                    out_arr *= gain_corr

    xf = min(int(xfade_s * SAMPLE_RATE), n // 6)
    if xf < 64:
        return out_arr.astype(np.float32)
    mono = out_arr if out_arr.ndim == 1 else 0.5 * (out_arr[:, 0] + out_arr[:, 1])
    head_m = mono[:xf] - float(np.mean(mono[:xf]))
    hn = float(np.linalg.norm(head_m)) + 1e-9
    rad = min(int(0.032 * SAMPLE_RATE), n // 5)
    best_end = n
    best_corr = -1e9
    for end_pos in range(max(xf + 256, n - rad), n + 1, 2):
        tail_m = mono[end_pos - xf : end_pos] - float(np.mean(mono[end_pos - xf : end_pos]))
        c = float(np.dot(head_m, tail_m)) / (hn * (float(np.linalg.norm(tail_m)) + 1e-9))
        if c > best_corr:
            best_corr = c
            best_end = end_pos
    head = out_arr[:xf]
    tail = out_arr[best_end - xf : best_end]
    ang = np.linspace(0.0, math.pi * 0.5, xf, dtype=np.float64)
    if out_arr.ndim == 2:
        ang = ang[:, None]
    out = out_arr[: best_end - xf].copy()
    out[:xf] = head * np.sin(ang) + tail * np.cos(ang)
    return out.astype(np.float32)


def measure_am_stats(audio: np.ndarray, sr: int = SAMPLE_RATE) -> tuple[float, float]:
    """Returns (p95/p10 10ms RMS ratio, 8..60 Hz relative envelope modulation depth)."""
    mono = audio if audio.ndim == 1 else 0.5 * (audio[:, 0] + audio[:, 1])
    b = max(1, int(0.01 * sr))
    n = (len(mono) // b) * b
    if n < b * 5:
        return 1.0, 0.0
    er = np.sqrt(np.mean(mono[:n].astype(np.float64).reshape(-1, b) ** 2, axis=1)) + 1e-7
    p95_p10 = float(np.percentile(er, 95) / np.percentile(er, 10))
    step = max(1, sr // 441)
    env = np.mean(np.abs(mono[: (len(mono) // step) * step]).reshape(-1, step), axis=1).astype(np.float64)
    env -= np.mean(env)
    am_rel = 0.0
    if len(env) >= 32:
        mag_am = np.abs(np.fft.rfft(env * np.hanning(len(env))))
        f_am = np.fft.rfftfreq(len(env), step / sr)
        m = (f_am >= 8.0) & (f_am <= 60.0)
        if np.any(m):
            am_rel = float(np.max(mag_am[m]) / (len(env) * 0.25 * (np.mean(np.abs(mono)) + 1e-6)))
    return p95_p10, am_rel


def trim_steady_loop(audio: np.ndarray, target_s: float = DEFAULT_LOOP_TARGET_S,
                     min_no_trim_s: float = DEFAULT_NO_TRIM_S) -> np.ndarray:
    """
    Preserves crisp <= 12.8s natural AC MOD loops verbatim (with safety boundary check);
    trims 20-97s FMOD tracks to a maximally steady, phase-locked seamless loop (~9.0s).
    """
    n = audio.shape[0]
    dur = n / SAMPLE_RATE
    if dur <= min_no_trim_s:
        return heal_short_loop(audio)

    target_n = int(round(target_s * SAMPLE_RATE))
    xf = min(int(0.075 * SAMPLE_RATE), target_n // 6)
    margin = int(0.40 * SAMPLE_RATE) if dur > target_s + 1.2 else 0
    search_end = max(margin + target_n + xf + 1000, n - margin)
    search_end = min(n, search_end)
    search_start = max(0, min(margin, search_end - target_n - xf - 1000))

    mono = audio if audio.ndim == 1 else (0.5 * (audio[:, 0] + audio[:, 1]))
    hop = int(0.15 * SAMPLE_RATE)
    best_pos = search_start
    best_score = -1e18

    med_rms = max(rms(mono[search_start:search_end]), 1e-5)
    b10 = 480  # 10 ms sub-blocks to detect AM flutter / gearshift gaps
    b_sp = int(0.25 * SAMPLE_RATE)
    hann_sp = np.hanning(b_sp)
    freqs_sp = np.fft.rfftfreq(b_sp, 1.0 / SAMPLE_RATE)
    sp_mask = (freqs_sp >= 90.0) & (freqs_sp <= 3200.0)
    # 24 log-frequency bins for fast spectral stability scoring (rejects pitch jumps inside 30-97s track laps)
    f_band_edges = np.geomspace(90.0, 3200.0, 25)
    f_bins = np.searchsorted(f_band_edges[1:-1], freqs_sp[sp_mask])

    for pos in range(search_start, max(search_start + 1, search_end - target_n - xf - 1024), hop):
        blk = mono[pos : pos + target_n + xf]
        n10 = (len(blk) // b10) * b10
        if n10 < b10 * 10:
            continue
        chunks10 = blk[:n10].reshape(-1, b10)
        er10 = np.sqrt(np.mean(chunks10.astype(np.float64) ** 2, axis=1)) + 1e-7
        flat10 = float(np.std(er10) / np.mean(er10))
        level_pen = abs(float(np.mean(er10)) - med_rms) / med_rms

        n_sp = max(1, len(blk) // b_sp)
        specs = []
        for si in range(min(n_sp, 10)):
            seg = blk[si * b_sp : (si + 1) * b_sp].astype(np.float64) * hann_sp
            mag = np.abs(np.fft.rfft(seg))[sp_mask]
            band_e = np.bincount(f_bins, weights=mag, minlength=24) + 1e-7
            band_e /= np.linalg.norm(band_e) + 1e-9
            specs.append(band_e)
        if len(specs) >= 2:
            S = np.stack(specs, axis=0)
            spec_drift = float(np.mean(np.std(S, axis=0)) * 24.0)
        else:
            spec_drift = 0.0

        score = -flat10 - 1.5 * spec_drift - 0.4 * level_pen
        if score > best_score:
            best_score = score
            best_pos = pos

    # Fine phase-lock within +-18ms around end for zero phase cancellation in overlap
    lag_rad = int(0.018 * SAMPLE_RATE)
    ref = mono[best_pos : best_pos + xf].astype(np.float64)
    ref -= ref.mean()
    ref_n = float(np.linalg.norm(ref)) + 1e-9
    base_end = best_pos + target_n
    best_lag = 0
    best_corr = -1e9
    for lag in range(-lag_rad, lag_rad + 1, 2):
        t0 = base_end + lag
        if t0 < best_pos + target_n // 2 or t0 + xf >= n:
            continue
        cand = mono[t0 : t0 + xf].astype(np.float64)
        cand -= cand.mean()
        c = float(np.dot(ref, cand)) / (ref_n * (float(np.linalg.norm(cand)) + 1e-9))
        if c > best_corr:
            best_corr = c
            best_lag = lag

    t_tail = min(max(best_pos + target_n // 2, base_end + best_lag), n - xf)
    body = audio[best_pos : t_tail + xf].astype(np.float64, copy=True)
    m_len = body.shape[0] - xf
    ang = np.linspace(0.0, math.pi * 0.5, xf, dtype=np.float64)
    if body.ndim == 2:
        ang = ang[:, None]
    out = body[:m_len].copy()
    out[:xf] = body[:xf] * np.sin(ang) + body[m_len:] * np.cos(ang)
    return out.astype(np.float32)


def trim_oneshot(audio: np.ndarray, max_s: float = 0.75) -> np.ndarray:
    """Trims leading/trailing dead air from one-shot gear/backfire impacts cleanly."""
    x = ensure_mono_or_stereo(audio).astype(np.float32, copy=True)
    n = x.shape[0]
    mag = np.abs(x) if x.ndim == 1 else np.max(np.abs(x), axis=1)
    peak = float(np.max(mag)) if mag.size else 0.0
    if peak < 1e-5:
        return x[: min(2048, len(x))]
    nz = np.where(mag > peak * 0.015)[0]
    if nz.size > 0:
        lead = max(0, int(nz[0]) - int(0.002 * SAMPLE_RATE))
        tail = min(n, int(nz[-1]) + int(0.025 * SAMPLE_RATE))
        max_n = int(round(max_s * SAMPLE_RATE))
        x = x[lead : min(tail, lead + max_n)]
    else:
        x = x[: min(n, int(round(max_s * SAMPLE_RATE)))]
    # Smooth 1.5ms attack + 8ms release fade so one-shots never click
    att = min(int(0.0015 * SAMPLE_RATE), len(x) // 8)
    if att > 4:
        wa = np.linspace(0.0, 1.0, att, dtype=np.float32)
        x[:att] *= wa[:, None] if x.ndim == 2 else wa
    rel = min(int(0.008 * SAMPLE_RATE), len(x) // 4)
    if rel > 4:
        w = np.linspace(1.0, 0.0, rel, dtype=np.float32)
        x[-rel:] *= w[:, None] if x.ndim == 2 else w
    return x


# ── RIFF / FEV + FSB5 Reader ──
def _rc(buf: bytes) -> list[tuple[bytes, bytes]]:
    i, out = 0, []
    while i + 8 <= len(buf):
        cid = buf[i : i + 4]
        sz = struct.unpack_from("<I", buf, i + 4)[0]
        out.append((cid, buf[i + 8 : i + 8 + sz]))
        i += 8 + sz + (sz & 1)
    return out


def _pl(buf: bytes) -> dict:
    out: dict = {}
    for cid, payload in _rc(buf):
        if cid == b"LIST" and len(payload) >= 4:
            out.setdefault(b"LIST:" + payload[:4], []).append(_pl(payload[4:]))
        else:
            out.setdefault(cid, []).append(payload)
    return out


def _gs(b16: bytes) -> str:
    return str(uuid.UUID(bytes_le=b16))


@dataclass
class FmodTrig:
    event_name: str
    param_name: str
    st: float
    en: float
    sub_idx: int
    sub_name: str
    ap: str | None
    root_val: float
    thr_t0: float | None
    thr_t1: float | None
    cone_t0: float | None
    cone_t1: float | None
    dist_t0: float | None = None
    dist_t1: float | None = None
    rpm_vol_pts: list[tuple[float, float]] = field(default_factory=list)
    bus_guid: str | None = None
    bus_gear_tag: str = "ALL"
    is_swarm_only: bool = False


class ParsedFmodBank:
    def __init__(self, bank_path: Path, ref_fsb5_dir: Path):
        if str(ref_fsb5_dir) not in sys.path:
            sys.path.insert(0, str(ref_fsb5_dir))
        import fsb5

        self.path = bank_path
        data = bank_path.read_bytes()
        self.guids = self._load_guids(bank_path.with_name("GUIDs.txt"))
        top = _pl(data[12:])
        self.fmt = struct.unpack_from("<I", top[b"FMT "][0], 0)[0] if b"FMT " in top else 0x90
        self.proj = top[b"LIST:PROJ"][0]
        self.fsb = fsb5.FSB5(data[data.find(b"FSB5") :])
        self._pcm_cache: dict[int, np.ndarray | None] = {}
        self._parse_fev()

    @staticmethod
    def _load_guids(gp: Path) -> dict[str, str]:
        out = {}
        if gp.exists():
            for ln in gp.read_text(errors="ignore").splitlines():
                ln = ln.strip()
                if ln and " " in ln:
                    gid, nm = ln.split(None, 1)
                    out[gid.strip("{}").lower()] = nm.strip()
        return out

    @staticmethod
    def _curve_root_val(pts: list[tuple[float, float]], min_x: float) -> float | None:
        cand = [xy for xy in pts if xy[0] > min_x]
        if not cand:
            return None
        x0, y0 = min(cand, key=lambda xy: abs(xy[1]))
        return round(x0 / (2.0 ** (y0 * 2.0)), 1)

    def _parse_fev(self) -> None:
        proj = self.proj
        is_092 = self.fmt >= 0x92
        prmb_len_off = 24 if is_092 else 21
        prmb_str_off = prmb_len_off + 2

        parms: dict[str, str] = {}
        for pm in proj.get(b"LIST:PRMS", [{}])[0].get(b"LIST:PARM", []):
            pb = pm[b"PRMB"][0]
            ulen = struct.unpack_from("<H", pb, prmb_len_off)[0]
            parms[_gs(pb[:16])] = pb[prmb_str_off : prmb_str_off + ulen].rstrip(b"\x00").decode("utf-8", "replace")
        self.parms = parms

        curvs: dict[str, list[tuple[float, float]]] = {}
        for c in proj.get(b"LIST:CRVS", [{}])[0].get(b"CURV", []):
            pts = [
                (struct.unpack_from("<f", c, 36 + k * 16)[0], struct.unpack_from("<f", c, 40 + k * 16)[0])
                for k in range((len(c) - 36) // 16)
            ]
            curvs[_gs(c[:16])] = pts

        pml_nodes = proj.get(b"LIST:PMLS", [{}])[0].get(b"LIST:PMLO", [])
        ctrl_parm: dict[str, str] = {}
        pmlos_by_guid: dict[str, tuple[str, bytes]] = {}
        if is_092:
            for pm in pml_nodes:
                pb = pm[b"PMLB"][0]
                pnm = parms.get(_gs(pb[16:32]), "?")
                pmlos_by_guid[_gs(pb[:16])] = (pnm, pb)
                ctro = pm.get(b"CTRO", [b""])[0]
                for o in range(4, len(ctro) - 15, 16):
                    ctrl_parm[_gs(ctro[o : o + 16])] = pnm

        ctrls: dict[str, list[tuple[str, int, list[tuple[float, float]]]]] = {}
        for c in proj.get(b"LIST:CTRS", [{}])[0].get(b"CTRL", []):
            if is_092:
                cg = _gs(c[:16])
                tg = _gs(c[16:32])
                pts = curvs.get(_gs(c[32:48]), [])
                pid = struct.unpack_from("<I", c, 48)[0]
                pn = ctrl_parm.get(cg, "?")
            else:
                tg = _gs(c[16:32])
                pn = parms.get(_gs(c[32:48]), "?")
                pts = curvs.get(_gs(c[48:64]), [])
                pid = struct.unpack_from("<I", c, 64)[0]
            ctrls.setdefault(tg, []).append((pn, pid, pts))

        buses: dict[str, list] = {}
        raw_gbus: dict[str, tuple[bytes, bytes]] = {}
        for sec, nt, ht in [(b"LIST:GBSS", b"LIST:GBUS", b"GBSB"), (b"LIST:MBSS", b"LIST:MBUS", b"MBSB"), (b"LIST:RBSS", b"LIST:RBUS", b"RBSB")]:
            for bn in proj.get(sec, [{}])[0].get(nt, []):
                gb = bn[ht][0]
                bg = _gs(gb[:16])
                buses[bg] = ctrls.get(bg, [])
                if sec == b"LIST:GBSS":
                    raw_gbus[bg] = (gb, bn.get(b"BUS ", [b""])[0])

        parent_bus: dict[str, str] = {}
        if is_092:
            for bg, (gb, b_ch) in raw_gbus.items():
                for src in (gb[16:], b_ch):
                    for o in range(len(src) - 15):
                        pg = _gs(src[o : o + 16])
                        if pg != bg and pg in buses:
                            parent_bus[bg] = pg
                            break
                    if bg in parent_bus:
                        break

        def bus_chain(bg: str | None) -> list:
            out, seen, cur = [], set(), bg
            while cur and cur not in seen:
                seen.add(cur)
                out.extend(buses.get(cur, []))
                cur = parent_bus.get(cur)
            return out

        wavs = {_gs(w[:16]): struct.unpack_from("<HI", w, 20)[1] for w in proj.get(b"LIST:WAVS", [{}])[0].get(b"WAV ", [])}
        wais: dict[str, dict] = {}
        for w in proj.get(b"LIST:WAIS", [{}])[0].get(b"LIST:WAIT", []):
            wb = w[b"WAIB"][0]
            inst = w[b"INST"][0]
            ig = _gs(wb[:16])
            wg = _gs(wb[16:32])
            ap_name, rt_val = None, 0.0
            rpm_range: tuple[float, float] | None = None
            spd_range: tuple[float, float] | None = None
            prngs: dict[str, tuple[float, float]] = {}
            for off in range(len(inst) - 20):
                cand = _gs(inst[off : off + 16])
                if cand not in parms:
                    continue
                if is_092 and off + 28 <= len(inst) and inst[off + 16 : off + 20] == b"\x20\x50\x00\x00":
                    v0, v1 = struct.unpack_from("<ff", inst, off + 20)
                    pnm = parms[cand]
                    prngs[pnm] = (float(v0), float(v1))
                    if pnm == "rpms" and (rpm_range is None or (v0 > 0.0 or v1 < 15999.0)):
                        rpm_range = (float(v0), float(v1))
                    elif pnm == "speed" and (spd_range is None or v1 > spd_range[1]):
                        spd_range = (float(v0), float(v1))
                elif not is_092 and ap_name is None:
                    ap_name = parms[cand]
                    rt_val = float(struct.unpack_from("<f", inst, off + 16)[0])
            bus_g = next((_gs(inst[o : o + 16]) for o in range(len(inst) - 15) if _gs(inst[o : o + 16]) in buses), None)
            wais[ig] = dict(
                wav=wavs.get(wg, -1),
                ap=ap_name,
                root=rt_val,
                bus=bus_g,
                ci=ctrls.get(ig, []),
                rng=rpm_range or spd_range,
                prngs=prngs,
            )

        muis: dict[str, list[dict]] = {}
        for m in proj.get(b"LIST:MUIS", [{}])[0].get(b"LIST:MUIT", []):
            mg = _gs(m[b"MUIB"][0][:16])
            inst = m[b"INST"][0]
            plst = m.get(b"PLST", [b""])[0]
            bus_g = next((_gs(inst[o : o + 16]) for o in range(len(inst) - 15) if _gs(inst[o : o + 16]) in buses), None)
            m_ci = ctrls.get(mg, [])
            subs = [wais[_gs(plst[o : o + 16])] for o in range(0, len(plst) - 15, 4) if _gs(plst[o : o + 16]) in wais]
            for s in subs:
                if s["bus"] is None:
                    s = dict(s, bus=bus_g)
                if m_ci:
                    s = dict(s, ci=s["ci"] + m_ci)
                muis.setdefault(mg, []).append(s)

        self.events: dict[str, list[FmodTrig]] = {}
        ev_map = {}
        pmlo_ev: dict[str, str] = {}
        for ev in proj.get(b"LIST:EVTS", [{}])[0].get(b"LIST:EVNT", []):
            eb = ev[b"EVTB"][0]
            eg = _gs(eb[:16])
            en = self.guids.get(eg, eg[:8]).rsplit("/", 1)[-1]
            ev_map[eg] = en
            if is_092:
                for o in range(len(eb) - 15):
                    pg = _gs(eb[o : o + 16])
                    if pg in pmlos_by_guid:
                        pmlo_ev[pg] = en

        def emit_trig(ev_short: str, pname: str, st: float, en: float, ig: str) -> None:
            items = [wais[ig]] if ig in wais else muis.get(ig, [])
            for w in items:
                si = w["wav"]
                if si < 0 or si >= len(self.fsb.samples):
                    continue
                smp = self.fsb.samples[si]
                if len(smp.data) <= 64:
                    continue
                bc = bus_chain(w["bus"]) if w["bus"] else []
                all_c = bc + w["ci"]
                thr_pts = [pts for nm, pid, pts in all_c if nm in ("throttle", "Xth", "Mth", "Lth") and pid == 0 and pts]
                has_dead_thr = is_092 and any(max(y for _, y in pts) < -12.0 for pts in thr_pts)
                active_thr = [pts for pts in thr_pts if max(y for _, y in pts) >= -12.0] if thr_pts else []
                use_thr = [] if has_dead_thr else (active_thr or thr_pts)
                t0, t1 = (use_thr[0][0][1], use_thr[0][-1][1]) if use_thr else ((-42.0, -42.0) if has_dead_thr else (None, None))
                cone = [pts for nm, pid, pts in all_c if nm == "Event Cone Angle" and pid == 0 and pts]
                c0, c1 = (cone[0][0][1], cone[0][-1][1]) if cone else (None, None)
                dist = [pts for nm, pid, pts in all_c if nm == "Distance" and pid == 0 and pts]
                d0, d1 = (dist[0][0][1], dist[0][-1][1]) if dist else (None, None)
                vc = [pts for nm, pid, pts in all_c if nm == "rpms" and pid == 0 and pts]
                pc = [pts for nm, pid, pts in w["ci"] if nm == "rpms" and pid == 1 and pts]
                sc = [pts for nm, pid, pts in w["ci"] if nm == "speed" and pid == 1 and pts]

                vr = w["root"]
                ap = w["ap"]
                if pc and ap is None:
                    r_est = self._curve_root_val(pc[0], 500.0)
                    if r_est is not None:
                        vr = r_est
                        ap = "rpms_curve"
                elif sc and ap is None and is_092:
                    s_est = self._curve_root_val(sc[0], 5.0)
                    if s_est is not None:
                        vr = s_est
                        ap = "speed_curve"

                rng = w["rng"] if (is_092 and w["rng"] is not None) else (st, en)
                swarm_pts = [pts for nm, pid, pts in bc if nm == "swarm" and pid == 0 and pts]
                is_swarm = bool(swarm_pts and swarm_pts[0][0][1] < -15.0 and swarm_pts[0][-1][1] > -5.0)
                gear_pts = [pts for nm, pid, pts in bc if nm == "gear" and pid == 0 and pts]
                gtag = "ALL"
                if gear_pts:
                    pk_g = [round(px) for px, py in gear_pts[0] if py > -3.0]
                    if pk_g:
                        gtag = f"gear={pk_g[0]}"
                else:
                    gk = sorted(k for k in w.get("prngs", {}) if k.startswith(("gi", "go")))
                    if gk:
                        gtag = gk[0]
                self.events.setdefault(ev_short, []).append(
                    FmodTrig(
                        event_name=ev_short,
                        param_name=pname,
                        st=rng[0],
                        en=rng[1],
                        sub_idx=si,
                        sub_name=smp.name or f"sub_{si}",
                        ap=ap,
                        root_val=vr,
                        thr_t0=t0,
                        thr_t1=t1,
                        cone_t0=c0,
                        cone_t1=c1,
                        dist_t0=d0,
                        dist_t1=d1,
                        rpm_vol_pts=vc[0] if vc else [],
                        bus_guid=w["bus"],
                        bus_gear_tag=gtag,
                        is_swarm_only=is_swarm,
                    )
                )

        if is_092:
            for pg, (pname, pb) in pmlos_by_guid.items():
                ev_short = pmlo_ev.get(pg)
                if not ev_short:
                    continue
                for off in range(32, len(pb) - 15, 4):
                    ig = _gs(pb[off : off + 16])
                    if ig in wais or ig in muis:
                        emit_trig(ev_short, pname, 0.0, 0.0, ig)
        else:
            for pm in pml_nodes:
                pb = pm[b"PMLB"][0]
                eg = _gs(pb[32:48])
                if eg not in ev_map:
                    continue
                ev_short = ev_map[eg]
                pname = parms.get(_gs(pb[16:32]), "?")
                for off in range(52, len(pb) - 23, 24):
                    ig = _gs(pb[off : off + 16])
                    st, du = struct.unpack_from("<ff", pb, off + 16)
                    emit_trig(ev_short, pname, st, st + du, ig)

    def decode_subsong_48k(self, sub_idx: int) -> np.ndarray | None:
        if sub_idx in self._pcm_cache:
            return self._pcm_cache[sub_idx]
        smp = self.fsb.samples[sub_idx]
        mode = int(self.fsb.header.mode)
        arr: np.ndarray | None = None
        if mode == 15:
            ogg_bytes = bytes(self.fsb.rebuild_sample(smp))
            with io.BytesIO(ogg_bytes) as bio:
                pcm, sr = sf.read(bio, dtype="float32")
            arr = resample_to_48k(ensure_mono_or_stereo(pcm), sr)
        elif mode == 2:
            raw = np.frombuffer(smp.data, dtype="<i2").astype(np.float32) / 32768.0
            if smp.channels >= 2:
                frames = len(raw) // smp.channels
                raw = raw[: frames * smp.channels].reshape(frames, smp.channels)[:, :2]
            arr = resample_to_48k(ensure_mono_or_stereo(raw), smp.frequency)
        elif mode == 3:
            raw = np.frombuffer(smp.data, dtype="<i4").astype(np.float32) / float(1 << 23)
            if smp.channels >= 2:
                frames = len(raw) // smp.channels
                raw = raw[: frames * smp.channels].reshape(frames, smp.channels)[:, :2]
            arr = resample_to_48k(ensure_mono_or_stereo(raw), smp.frequency)
        if arr is not None and rms(arr) < SILENT_RMS_FLOOR:
            arr = None
        self._pcm_cache[sub_idx] = arr
        return arr


def rpm_vol_window(pts: list[tuple[float, float]], max_limit: float = 15000.0) -> tuple[float, float, float, float] | None:
    if not pts:
        return None
    pk = max(y for _, y in pts)
    if pk < -15.0:
        return None
    hi_pts = [x for x, y in pts if y >= pk - 0.6]
    act_pts = [x for x, y in pts if y > -22.0]
    if not hi_pts or not act_pts:
        return None
    return (min(act_pts), min(hi_pts), max(hi_pts), max(act_pts))


def assign_smooth_windows(bands: list[dict], bottom_clamp: bool = True, top_clamp: bool = True) -> None:
    """
    Assigns continuous dual-band equal-power crossover windows strictly ordered by root RPM.
    Spans 86% of each [cur.root .. nxt.root] interval so pitch/harmonic shifts morph seamlessly
    with zero 25ms 'Do-Re-Mi' step jumps while strictly forbidding 3+ band comb stacking.
    """
    bands.sort(key=lambda b: (b["root"], b["st"], b["en"]))
    for i in range(len(bands)):
        b = bands[i]
        b["w_min"] = 0.0 if (i == 0 and bottom_clamp) else float(b["st"])
        b["w_fin"] = 0.0 if (i == 0 and bottom_clamp) else float(b["st"])
        b["w_fout"] = 99999.0 if (i == len(bands) - 1 and top_clamp) else float(b["en"])
        b["w_max"] = 99999.0 if (i == len(bands) - 1 and top_clamp) else float(b["en"])

    for i in range(len(bands) - 1):
        cur, nxt = bands[i], bands[i + 1]
        dr = max(120.0, nxt["root"] - cur["root"])
        mid = 0.5 * (cur["root"] + nxt["root"])
        # Bounded strictly inside [cur.root, nxt.root] -> guaranteed zero >=3 band overlaps!
        hw = 0.43 * dr
        cur["w_fout"] = max(cur["w_fin"], mid - hw)
        cur["w_max"] = max(cur["w_fout"] + 40.0, mid + hw)
        nxt["w_min"] = cur["w_fout"]
        nxt["w_fin"] = cur["w_max"]

    if bands:
        if bottom_clamp:
            bands[0]["w_min"] = 0.0
            bands[0]["w_fin"] = 0.0
        if top_clamp:
            bands[-1]["w_fout"] = 99999.0
            bands[-1]["w_max"] = 99999.0
        for b in bands:
            b["w_fin"] = max(b["w_fin"], b["w_min"])
            b["w_fout"] = max(b["w_fout"], b["w_fin"])
            b["w_max"] = max(b["w_max"], b["w_fout"])


def assign_f125_fmod_windows(bands: list[dict]) -> None:
    """
    Replicates true FMOD Studio F1 25 narrow crossfades (fw = 37..150 RPM) so >=78% of the RPM
    band plays a single unphased real recording instead of comb-filtering two offset loops together.
    """
    bands.sort(key=lambda b: (b["root"], b["st"], b["en"]))
    if not bands:
        return
    bands[0]["w_min"] = 0.0
    bands[0]["w_fin"] = 0.0
    for i in range(len(bands) - 1):
        cur, nxt = bands[i], bands[i + 1]
        dr = max(120.0, nxt["root"] - cur["root"])
        if i == 0 and cur["root"] <= 4200.0:
            mid = min(4650.0, 0.5 * (cur["root"] + nxt["root"]))
            hw = min(180.0, max(60.0, 0.25 * (mid - cur["root"])))
        else:
            mid = 0.5 * (cur["root"] + nxt["root"])
            hw = min(max(0.11 * dr, 38.0), 95.0)
        lo = max(cur["w_fin"] + 25.0, mid - hw)
        hi = max(lo + 40.0, mid + hw)
        cur["w_fout"] = lo
        cur["w_max"] = hi
        nxt["w_min"] = lo
        nxt["w_fin"] = hi
    bands[-1]["w_fout"] = 99999.0
    bands[-1]["w_max"] = 99999.0


def _screech_ratio(pcm: np.ndarray, sr: int = SAMPLE_RATE) -> float:
    """Energy ratio in the harsh 1350..1900 Hz whine band (flags MCL39 screech stems)."""
    x = pcm if pcm.ndim == 1 else 0.5 * (pcm[:, 0] + pcm[:, 1])
    nfft = min(len(x), 32768)
    if nfft < 512:
        return 0.0
    sp = np.abs(np.fft.rfft(x[:nfft].astype(np.float64) * np.hanning(nfft))) ** 2
    fr = np.fft.rfftfreq(nfft, 1.0 / sr)
    tot = float(np.sum(sp)) + 1e-12
    return float(np.sum(sp[(fr >= 1350.0) & (fr <= 1900.0)]) / tot)


def assign_wide_coherent_windows(bands: list[dict]) -> None:
    """
    Assigns wide equal-power dual-band crossfade windows (hw = 0.44 * dr) over curated anchors
    plus a smooth 4150..4650 RPM idle handoff while strictly forbidding 3+ band overlap.
    """
    bands.sort(key=lambda b: (b["root"], b["st"], b["en"]))
    if not bands:
        return
    bands[0]["w_min"] = 0.0
    bands[0]["w_fin"] = 0.0
    for i in range(len(bands) - 1):
        cur, nxt = bands[i], bands[i + 1]
        if i == 0 and cur["root"] <= 4500.0:
            lo = 4150.0
            hi = min(4650.0, max(4350.0, nxt["root"] - 100.0))
            if cur["w_fin"] + 25.0 > lo:
                lo = cur["w_fin"] + 25.0
            hi = max(lo + 80.0, hi)
        else:
            dr = max(140.0, nxt["root"] - cur["root"])
            mid = 0.5 * (cur["root"] + nxt["root"])
            hw = 0.44 * dr
            lo = max(cur["w_fin"] + 25.0, mid - hw)
            hi = max(lo + 60.0, mid + hw)
        cur["w_fout"] = lo
        cur["w_max"] = hi
        nxt["w_min"] = lo
        nxt["w_fin"] = hi
    bands[-1]["w_fout"] = 99999.0
    bands[-1]["w_max"] = 99999.0


def curate_smooth_anchors(bands: list[dict], target_anchors: int = 8) -> list[dict]:
    """
    Reduces dense 500-RPM ladders (~15-17 stems) to ~8 evenly spaced timbrally coherent anchors,
    rejecting high-whine (gw > 0.20) or centroid outliers before assigning 0.44*dr crossfades.
    """
    bands.sort(key=lambda b: (b["root"], b["st"], b["en"]))
    if len(bands) <= target_anchors:
        assign_wide_coherent_windows(bands)
        return bands

    metrics = []
    for b in bands:
        dur = b["pcm"].shape[0] / SAMPLE_RATE
        cent = _spectral_centroid_hz(b["pcm"])
        gw = _screech_ratio(b["pcm"])
        metrics.append((dur, cent, gw))

    # Build clean centroid trend line for outlier detection.
    clean_pts = [(bands[i]["root"], metrics[i][1]) for i in range(len(bands))
                 if metrics[i][2] <= 0.18 and metrics[i][0] >= 1.2]
    if not clean_pts:
        clean_pts = [(bands[i]["root"], metrics[i][1]) for i in range(len(bands))]
    clean_roots = np.array([p[0] for p in clean_pts], dtype=np.float64)
    clean_cents = np.array([p[1] for p in clean_pts], dtype=np.float64)

    first = bands[0]
    last_idx = len(bands) - 1
    if metrics[-1][2] > 0.20 and len(bands) >= 3 and metrics[-2][2] <= 0.20 and bands[-2]["root"] >= 11400.0:
        last_idx = len(bands) - 2
    last = bands[last_idx]

    k_mid = max(0, target_anchors - 2)
    mid_pool = list(range(1, last_idx))
    picks: list[dict] = []
    if k_mid > 0 and mid_pool:
        lo_t = max(first["root"] + 900.0, bands[mid_pool[0]]["root"])
        hi_t = min(last["root"] - 700.0, bands[mid_pool[-1]]["root"])
        targets = np.linspace(lo_t, hi_t, k_mid) if hi_t > lo_t + 200.0 else [lo_t]
        used: set[int] = set()
        prev_root = first["root"]
        for rem_slots, t_rpm in enumerate(targets):
            min_rem_span = 420.0 * max(1, k_mid - rem_slots)
            best_idx = None
            best_cost = 1e18
            for idx in mid_pool:
                if idx in used:
                    continue
                r = bands[idx]["root"]
                if r < prev_root + 480.0 or r > last["root"] - 420.0:
                    continue
                if last["root"] - r < min_rem_span * 0.65 and idx != mid_pool[-1]:
                    pass
                dur, cent, gw = metrics[idx]
                exp_cent = float(np.interp(r, clean_roots, clean_cents))
                dist_cost = abs(r - float(t_rpm)) / 500.0
                screech_cost = (200.0 if gw > 0.20 else 0.0) + 35.0 * max(0.0, gw - 0.14)
                short_cost = 1.5 if dur < 1.5 else (0.4 if dur < 3.0 else 0.0)
                cent_cost = abs(cent - exp_cent) / 450.0
                shared_bonus = -0.35 if (bands[idx]["flags"] & FLAG_SHARED_ON_OFF) else 0.0
                cost = dist_cost + screech_cost + short_cost + cent_cost + shared_bonus
                if cost < best_cost:
                    best_cost = cost
                    best_idx = idx
            if best_idx is not None:
                used.add(best_idx)
                picks.append(bands[best_idx])
                prev_root = bands[best_idx]["root"]

    curated = [first] + picks + [last]
    assign_wide_coherent_windows(curated)
    return curated


def assign_vrc_fmod_windows(bands: list[dict]) -> None:
    """
    Preserves true VRC FA26 FMOD trigger overlaps with wider smooth morph transitions (cap 460 RPM)
    and an idle transition locked at 4150..4650 RPM while strictly preventing 3+ band overlap.
    """
    bands.sort(key=lambda b: (b["st"], b["root"], b["en"]))
    if not bands:
        return
    bands[0]["w_min"] = 0.0
    bands[0]["w_fin"] = 0.0
    for i in range(len(bands) - 1):
        cur, nxt = bands[i], bands[i + 1]
        if i == 0 and cur["root"] <= 4300.0:
            lo, hi = 4150.0, 4650.0
        else:
            ov_lo, ov_hi = float(nxt["st"]), float(cur["en"])
            if ov_hi > ov_lo + 40.0:
                c = 0.5 * (ov_lo + ov_hi)
                hw = min(0.5 * (ov_hi - ov_lo), 460.0)
            else:
                c = 0.5 * (cur["root"] + nxt["root"])
                hw = min(max(0.28 * max(120.0, nxt["root"] - cur["root"]), 100.0), 460.0)
            lo = max(cur["w_fin"] + 40.0, c - hw)
            hi = max(lo + 60.0, c + hw)
        cur["w_fout"] = lo
        cur["w_max"] = hi
        nxt["w_min"] = lo
        nxt["w_fin"] = hi
    bands[-1]["w_fout"] = 99999.0
    bands[-1]["w_max"] = 99999.0


def _estimate_harmonic_score(pcm: np.ndarray, target_rpm: float, sr: int = SAMPLE_RATE) -> float:
    """Measures how strongly a trimmed steady slice contains V6 harmonics matching target_rpm."""
    if target_rpm < 1500.0 or pcm.shape[0] < 4096:
        return 0.0
    mono = pcm if pcm.ndim == 1 else 0.5 * (pcm[:, 0] + pcm[:, 1])
    n_seg = min(len(mono), 32768)
    seg = mono[:n_seg].astype(np.float64) * np.hanning(n_seg)
    nfft = 65536
    sp = np.abs(np.fft.rfft(seg, n=nfft)) ** 2
    df = sr / nfft
    tot = float(np.sum(sp)) + 1e-12
    fc = target_rpm / 60.0
    hits = 0.0
    for order in (1.0, 1.5, 2.0, 3.0, 4.5, 6.0):
        f = fc * order
        lo = max(1, int((f - 8.0) / df))
        hi = min(len(sp), int((f + 8.0) / df) + 1)
        if hi > lo:
            hits += float(np.max(sp[lo:hi]))
    return hits / tot


def extract_vrc_style_layer(
    bank: ParsedFmodBank,
    ev_name: str,
    is_on: bool,
    cone_pref: str | None = None,
    trim_s: float = DEFAULT_LOOP_TARGET_S,
) -> list[dict]:
    """Extracts clean continuous engine_int / engine_ext stems for VRC FA26, W16, and A525 style banks."""
    trigs = [t for t in bank.events.get(ev_name, []) if t.param_name == "rpms"]
    # First group candidate triggers by sub_idx / effective root to avoid multi-track stacking
    raw_cands: list[dict] = []

    for t in trigs:
        low_nm = t.sub_name.lower()
        if any(k in low_nm for k in ("second_phase", "startup", "flutter", "missgear")):
            continue
        if "redline" in low_nm or (t.ap is None and t.st >= 12400.0):
            continue
        if "w16_upshift_1" in low_nm:
            # Skip redundant un-rooted alt upshift (w16_upshift_2 covers 10640 cleanly)
            continue
        if t.dist_t0 is not None and t.dist_t0 < -15.0:
            continue
        if t.thr_t0 is not None and t.thr_t1 is not None:
            if max(t.thr_t0, t.thr_t1) < -20.0:
                continue
            if is_on and not (t.thr_t1 > -5.0 and t.thr_t0 < -15.0):
                continue
            if (not is_on) and not (t.thr_t0 > -10.0 and t.thr_t1 < -15.0):
                continue
        if cone_pref == "rear" and t.cone_t0 is not None and t.cone_t1 is not None:
            if t.cone_t0 < -20.0:
                continue
        elif t.cone_t0 is not None and t.cone_t1 is not None:
            if max(t.cone_t0, t.cone_t1) < -20.0:
                continue

        pcm = bank.decode_subsong_48k(t.sub_idx)
        dur_orig = pcm.shape[0] / SAMPLE_RATE if pcm is not None else 0.0
        if pcm is None or dur_orig < 0.70:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        p95, am_rel = measure_am_stats(pcm)
        is_low_band = t.en <= 7800.0 or "idle" in low_nm or "very_low" in low_nm
        max_am = 0.21 if (not is_on and is_low_band) else 0.165
        max_p95 = 2.40 if (not is_on and is_low_band) else 2.25
        if p95 > max_p95 or am_rel > max_am:
            continue

        # Allow idle stems to bend smoothly above idle RPM instead of holding a frozen flat note
        fixed_pitch = False
        root = float(t.root_val)
        if "w16_low_on_eng" in low_nm and root > 9000.0:
            root = 6300.0
        if root < 1000.0:
            if "idle" in low_nm or low_nm == "ide" or t.en <= 4600.0:
                root = 4000.0
            elif "upshift_2" in low_nm or "upshift" in low_nm:
                root = 10640.0
            else:
                root = 0.5 * (max(t.st, 3500.0) + min(t.en, 13000.0))

        # Prefer short pure steady loops over 70-97s lap files and close mics over far mics
        is_far = 1 if ("far" in low_nm or (t.dist_t0 is not None and t.dist_t0 < -10.0)) else 0
        is_long = 1 if dur_orig > 18.0 else 0
        trimmed = trim_steady_loop(pcm, target_s=trim_s, min_no_trim_s=DEFAULT_NO_TRIM_S)
        h_score = _estimate_harmonic_score(trimmed, root)
        p95_t, am_t = measure_am_stats(trimmed)
        if p95_t > 2.45 or am_t > 0.21:
            continue
        score = (-is_far * 100.0) + (-is_long * 5.0) + h_score * 10.0 - am_t * 20.0 - 0.5 * p95_t
        raw_cands.append(
            dict(
                pcm=trimmed,
                root=root,
                flags=FLAG_LOOP | (FLAG_FIXED_PITCH if fixed_pitch else 0),
                st=float(t.st),
                en=min(float(t.en), 20000.0),
                from_curve=False,
                name=t.sub_name,
                score=score,
                sub_idx=t.sub_idx,
            )
        )

    # Deduplicate only closely overlapping roots while preserving distinct low-band bridges (e.g. W17 7300 + 7500)
    raw_cands.sort(key=lambda b: (b["root"], -b["score"]))
    dedup: list[dict] = []
    for b in raw_cands:
        if dedup and abs(dedup[-1]["root"] - b["root"]) < 180.0:
            if b["score"] > dedup[-1]["score"]:
                dedup[-1] = b
            continue
        dedup.append(b)
    if len(dedup) > MAX_BANDS_PER_LAYER:
        idx = np.linspace(0, len(dedup) - 1, MAX_BANDS_PER_LAYER, dtype=int)
        dedup = [dedup[i] for i in idx]
    assign_smooth_windows(dedup)
    return dedup


def extract_vrc_limiter(bank: ParsedFmodBank, ev_name: str = "engine_int") -> tuple[np.ndarray, float] | None:
    """Extracts smooth *_redline* stem with centroid >= 420 Hz (no 60Hz hum) when AM modulation passes threshold."""
    for t in bank.events.get(ev_name, []):
        if "redline" not in t.sub_name.lower():
            continue
        pcm = bank.decode_subsong_48k(t.sub_idx)
        if pcm is None or (pcm.shape[0] / SAMPLE_RATE) < 0.35:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        p95, am_rel = measure_am_stats(pcm)
        if p95 <= 1.85 and am_rel <= 0.14:
            root = float(t.root_val) if t.root_val >= 8000.0 else 12800.0
            return level_to_rms(heal_short_loop(pcm), 0.155), root
    return None


def extract_hahmad_layer(
    bank: ParsedFmodBank,
    ev_name: str,
    is_on: bool,
    eq_filters: list[dict] | None = None,
    trim_s: float = DEFAULT_LOOP_TARGET_S,
    min_dur_s: float = 0.85,
) -> list[dict]:
    """
    Extracts non-chattering, close-mic 500-RPM ladder stems for hahmad FMOD banks (SF25, RB21, MCL39).
    Uses crisp tight windows instead of wide FMOD curve overlaps to prevent dual-stem comb phasing.
    """
    ev_trigs = bank.events.get(ev_name, [])
    fam_roots: dict[tuple[str, int], set[int]] = {}
    for t in ev_trigs:
        if t.root_val < 2000.0 or (t.dist_t0 is not None and t.dist_t0 < -15.0):
            continue
        if t.thr_t0 is None or t.thr_t1 is None or max(t.thr_t0, t.thr_t1) < -20.0:
            continue
        is_trig_on = t.thr_t1 > -5.0 and t.thr_t0 < -15.0
        is_trig_off = t.thr_t0 > -10.0 and t.thr_t1 < -15.0
        if (is_on and is_trig_on) or ((not is_on) and is_trig_off):
            fk = (t.param_name, len(t.sub_name))
            fam_roots.setdefault(fk, set()).add(int(round(t.root_val / 450.0) * 450))
    dom_fam = max(fam_roots, key=lambda fk: (len(fam_roots[fk]), 1 if fk[0] == "rpms" else 0)) if fam_roots else None

    best_by_root: dict[int, tuple[tuple, FmodTrig]] = {}

    for t in ev_trigs:
        if t.root_val < 2000.0:
            continue
        if t.param_name == "Distance" and t.st > 10.0:
            continue
        if t.dist_t0 is not None and t.dist_t0 < -15.0:
            continue
        if t.thr_t0 is None or t.thr_t1 is None:
            continue
        if max(t.thr_t0, t.thr_t1) < -20.0:
            continue
        is_trig_on = t.thr_t1 > -5.0 and t.thr_t0 < -15.0
        is_trig_off = t.thr_t0 > -10.0 and t.thr_t1 < -15.0
        if is_on and not is_trig_on:
            continue
        if (not is_on) and not is_trig_off:
            continue

        pcm = bank.decode_subsong_48k(t.sub_idx)
        if pcm is None:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        dur_s = pcm.shape[0] / SAMPLE_RATE
        if dur_s < min_dur_s:
            continue
        p95, am_rel = measure_am_stats(pcm)
        max_am = 0.21 if (not is_on and t.root_val < 5200.0) else 0.165
        if p95 > 2.25 or am_rel > max_am:
            continue

        win = rpm_vol_window(t.rpm_vol_pts)
        fam_match = 1 if (dom_fam is not None and (t.param_name, len(t.sub_name)) == dom_fam) else 0
        pml_score = 3 if t.param_name == "rpms" else (2 if t.param_name in ("Xapp", "Mapp", "Lapp") else 1)
        win_score = 1 if win is not None else 0
        key = int(round(t.root_val / 450.0) * 450)
        rank = (fam_match, pml_score, win_score, min(dur_s, 9.0), -p95, -am_rel)
        if key not in best_by_root or rank > best_by_root[key][0]:
            best_by_root[key] = (rank, t)

    out = []
    for key in sorted(best_by_root):
        _, t = best_by_root[key]
        pcm = bank.decode_subsong_48k(t.sub_idx)
        if pcm is None:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        if eq_filters:
            pcm = apply_biquads(pcm, eq_filters)
        pcm = trim_steady_loop(pcm, target_s=trim_s, min_no_trim_s=DEFAULT_NO_TRIM_S)
        out.append(
            dict(
                pcm=pcm,
                root=float(t.root_val),
                flags=FLAG_LOOP,
                st=max(2000.0, float(t.root_val) - 380.0),
                en=min(20000.0, float(t.root_val) + 380.0),
                from_curve=False,
                name=f"wav#{t.sub_idx}",
            )
        )

    out.sort(key=lambda b: b["root"])
    dedup: list[dict] = []
    for b in out:
        if dedup and abs(dedup[-1]["root"] - b["root"]) < 360.0:
            continue
        dedup.append(b)
    if len(dedup) > MAX_BANDS_PER_LAYER:
        idx = np.linspace(0, len(dedup) - 1, MAX_BANDS_PER_LAYER, dtype=int)
        dedup = [dedup[i] for i in idx]
    assign_smooth_windows(dedup)
    return dedup


def extract_f125_coherent_layer(
    bank: ParsedFmodBank,
    is_on: bool,
    preferred_buses: tuple[str, ...] = (),
    companion_buses: tuple[str, ...] = (),
    include_idle: bool = True,
    skip_sub_ids: tuple[int, ...] = (),
    trim_s: float = DEFAULT_LOOP_TARGET_S,
    min_dur_s: float = 0.72,
    max_dur_s: float = 25.0,
) -> list[dict]:
    """
    Extracts a timbrally coherent single-bus RPM ladder from FMT=0x92 F1 25 cockpit banks,
    filling only missing RPM rungs from same-family companion buses plus genuine 3950 RPM idle.
    """
    trigs = bank.events.get("turbo", []) + bank.events.get("engine_int", [])

    def matches_load(t: FmodTrig) -> bool:
        if t.thr_t0 is None or t.thr_t1 is None:
            return False
        return (t.thr_t1 > -5.0 and t.thr_t0 < -15.0) if is_on else (t.thr_t0 > -10.0 and t.thr_t1 < -15.0)

    def collect_from_buses(bus_prefixes: tuple[str, ...]) -> dict[int, tuple[tuple, float, np.ndarray, str, int]]:
        bins: dict[int, tuple[tuple, float, np.ndarray, str, int]] = {}
        for t in trigs:
            if t.ap != "rpms_curve" or t.root_val < 4300.0 or t.is_swarm_only:
                continue
            if t.sub_idx in skip_sub_ids or not matches_load(t):
                continue
            bg = t.bus_guid or ""
            if bus_prefixes and not any(bg.startswith(p) for p in bus_prefixes):
                continue
            pcm = bank.decode_subsong_48k(t.sub_idx)
            if pcm is None:
                continue
            pcm = ensure_mono_or_stereo(pcm)
            dur_s = pcm.shape[0] / SAMPLE_RATE
            if dur_s < min_dur_s or dur_s > max_dur_s:
                continue
            p95, am_rel = measure_am_stats(pcm)
            if p95 > 2.40:
                continue
            # Prefer exact preferred bus order, longer stable stems (>= 1.5s), and low flutter
            b_pri = 0
            if bus_prefixes:
                for pi, pref in enumerate(bus_prefixes):
                    if bg.startswith(pref):
                        b_pri = len(bus_prefixes) - pi
                        break
            bkey = int(round(t.root_val / 350.0) * 350)
            rank = (b_pri, 1 if dur_s >= 1.5 else 0, min(dur_s, 10.0), -am_rel, -p95)
            if bkey not in bins or rank > bins[bkey][0]:
                bins[bkey] = (rank, float(t.root_val), pcm, f"sub#{t.sub_idx}", t.sub_idx)
        return bins

    # Auto-detect best coherent primary bus if preferred_buses yields < 4 stems
    chosen_bins = collect_from_buses(preferred_buses) if preferred_buses else {}
    if len(chosen_bins) < 4:
        all_bins_by_bus: dict[str, set[int]] = {}
        for t in trigs:
            if t.ap == "rpms_curve" and t.root_val >= 4300.0 and not t.is_swarm_only and matches_load(t) and t.bus_guid:
                all_bins_by_bus.setdefault(t.bus_guid, set()).add(int(round(t.root_val / 350.0) * 350))
        if all_bins_by_bus:
            best_bg = max(all_bins_by_bus, key=lambda g: len(all_bins_by_bus[g]))
            chosen_bins = collect_from_buses((best_bg,))

    selected: list[dict] = []
    for bkey in sorted(chosen_bins):
        _, root_v, pcm, nm, sidx = chosen_bins[bkey]
        trimmed = trim_steady_loop(pcm, target_s=trim_s, min_no_trim_s=DEFAULT_NO_TRIM_S)
        selected.append(dict(pcm=trimmed, root=root_v, flags=FLAG_LOOP, st=root_v - 300.0, en=root_v + 300.0, name=nm, sub_idx=sidx))

    if companion_buses:
        comp_bins = collect_from_buses(companion_buses)
        for bkey in sorted(comp_bins):
            _, root_v, pcm, nm, sidx = comp_bins[bkey]
            if all(abs(b["root"] - root_v) >= 360.0 for b in selected):
                trimmed = trim_steady_loop(pcm, target_s=trim_s, min_no_trim_s=DEFAULT_NO_TRIM_S)
                selected.append(dict(pcm=trimmed, root=root_v, flags=FLAG_LOOP, st=root_v - 300.0, en=root_v + 300.0, name=nm, sub_idx=sidx))

    if include_idle:
        idle_cands = []
        for t in trigs:
            if t.ap != "rpms_curve" or not (3500.0 <= t.root_val <= 4250.0):
                continue
            if t.sub_idx in skip_sub_ids:
                continue
            pcm = bank.decode_subsong_48k(t.sub_idx)
            if pcm is None:
                continue
            pcm = ensure_mono_or_stereo(pcm)
            dur_s = pcm.shape[0] / SAMPLE_RATE
            if dur_s < 2.0 or dur_s > max_dur_s:
                continue
            _, am_rel = measure_am_stats(pcm)
            idle_cands.append((1 if matches_load(t) else 0, min(dur_s, 12.0), -am_rel, float(t.root_val), pcm, t.sub_idx))
        if idle_cands:
            idle_cands.sort(key=lambda x: x[:3], reverse=True)
            _, _, _, rt_i, pcm_i, sidx_i = idle_cands[0]
            if all(abs(b["root"] - rt_i) >= 400.0 for b in selected):
                selected.append(
                    dict(
                        pcm=trim_steady_loop(pcm_i, target_s=trim_s, min_no_trim_s=DEFAULT_NO_TRIM_S),
                        root=rt_i,
                        flags=FLAG_LOOP | FLAG_SHARED_ON_OFF,
                        st=0.0,
                        en=4800.0,
                        name=f"idle#{sidx_i}",
                        sub_idx=sidx_i,
                    )
                )

    selected.sort(key=lambda b: b["root"])
    dedup: list[dict] = []
    for b in selected:
        if dedup and abs(dedup[-1]["root"] - b["root"]) < 240.0:
            continue
        dedup.append(b)
    if len(dedup) > MAX_BANDS_PER_LAYER:
        idx = np.linspace(0, len(dedup) - 1, MAX_BANDS_PER_LAYER, dtype=int)
        dedup = [dedup[i] for i in idx]
    assign_f125_fmod_windows(dedup)
    return dedup


def bridge_missing_rungs(on_bands: list[dict], source_layer: list[dict], max_fill_rpm: float = 6300.0,
                        max_gap_rpm: float = 1100.0) -> list[dict]:
    """
    Fills missing sub-6300 RPM rungs (e.g. MCL39 ON 5502/6000) using identical shared stems marked
    with FLAG_SHARED_ON_OFF so native DSP phase-locks ON and OFF cursors (zero comb-filtering!).
    """
    if not source_layer or not on_bands:
        return on_bands
    merged = list(on_bands)
    merged.sort(key=lambda b: b["root"])
    for b in source_layer:
        if b["root"] <= max_fill_rpm and all(abs(b["root"] - cur["root"]) >= 360.0 for cur in merged):
            # Mark BOTH source and target copy as SHARED_ON_OFF so audio cursors stay 100% phase-locked!
            b["flags"] |= FLAG_SHARED_ON_OFF
            merged.append(dict(b, pcm=b["pcm"].copy(), flags=int(b["flags"]) | FLAG_SHARED_ON_OFF))
    merged.sort(key=lambda b: b["root"])
    if len(merged) > MAX_BANDS_PER_LAYER:
        idx = np.linspace(0, len(merged) - 1, MAX_BANDS_PER_LAYER, dtype=int)
        merged = [merged[i] for i in idx]
    assign_f125_fmod_windows(merged)
    return merged


def extract_split_gearbox_whine(
    split_bank: ParsedFmodBank,
    min_root_rpm: float = 9500.0,
    max_root_rpm: float = 11600.0,
    root_mps: float = 54.0,
) -> tuple[np.ndarray, float] | None:
    """Isolates straight-cut cockpit gearbox whine from right channel of a Split F1 25 bank."""
    cands = []
    for t in split_bank.events.get("turbo", []):
        if t.ap != "rpms_curve" or not (min_root_rpm <= t.root_val <= max_root_rpm):
            continue
        pcm = split_bank.decode_subsong_48k(t.sub_idx)
        if pcm is None or pcm.ndim < 2 or pcm.shape[1] < 2 or (pcm.shape[0] / SAMPLE_RATE) < 2.2:
            continue
        r_ch = pcm[:, 1].astype(np.float64)
        l_ch = pcm[:, 0].astype(np.float64)
        r_rms = float(np.sqrt(np.mean(r_ch ** 2)))
        l_rms = float(np.sqrt(np.mean(l_ch ** 2))) + 1e-6
        if r_rms <= l_rms * 1.15:
            continue
        whine_raw = apply_biquads(
            (r_ch - 0.55 * l_ch).astype(np.float32),
            [{"type": "highpass", "hz": 1050.0, "q": 0.707}, {"type": "lowpass", "hz": 5600.0, "q": 0.707}],
        )
        cands.append((r_rms / l_rms, min(pcm.shape[0] / SAMPLE_RATE, 9.0), whine_raw))
    if not cands:
        return None
    cands.sort(key=lambda x: (x[0], x[1]), reverse=True)
    return level_to_rms(trim_steady_loop(cands[0][2], target_s=DEFAULT_LOOP_TARGET_S), 0.115, max_boost=4.5), root_mps


def fill_low_rpm_gap(layer: list[dict], source_low_layer: list[dict], threshold_rpm: float = 5400.0,
                     eq_filters: list[dict] | None = None) -> list[dict]:
    """Fills missing idle/low-RPM bands if a layer starts above threshold_rpm (avoids 0.48x pitch stretch)."""
    if not source_low_layer:
        return layer
    layer_sorted = sorted(layer, key=lambda b: b["root"])
    non_idle = [b for b in layer_sorted if b["root"] > 4500.0]
    first_active = non_idle[0]["root"] if non_idle else 99999.0
    if first_active <= threshold_rpm and len(layer_sorted) > 0 and layer_sorted[0]["root"] <= 4400.0:
        return layer
    existing_roots = [b["root"] for b in layer_sorted]
    extra = []
    for b in source_low_layer:
        if b["root"] < first_active - 350.0 and all(abs(b["root"] - er) >= 340.0 for er in existing_roots):
            pcm = apply_biquads(b["pcm"], eq_filters) if eq_filters else b["pcm"].copy()
            nb = dict(b, pcm=pcm, from_curve=False)
            extra.append(nb)
            existing_roots.append(b["root"])
    merged = extra + layer_sorted
    merged.sort(key=lambda b: b["root"])
    if len(merged) > MAX_BANDS_PER_LAYER:
        idx = np.linspace(0, len(merged) - 1, MAX_BANDS_PER_LAYER, dtype=int)
        merged = [merged[i] for i in idx]
    assign_smooth_windows(merged)
    return merged


def _spectral_centroid_hz(pcm: np.ndarray, sr: int = SAMPLE_RATE) -> float:
    x = pcm if pcm.ndim == 1 else 0.5 * (pcm[:, 0] + pcm[:, 1])
    nfft = min(len(x), 32768)
    if nfft < 256:
        return 0.0
    sp = np.abs(np.fft.rfft(x[:nfft].astype(np.float64) * np.hanning(nfft))) ** 2
    fr = np.fft.rfftfreq(nfft, 1.0 / sr)
    return float(np.sum(fr * sp) / (np.sum(sp) + 1e-12))


def normalize_layer_pair(on_bands: list[dict], off_bands: list[dict], target_on_rms: float = 0.165) -> tuple[list[dict], list[dict]]:
    """Matches ON/OFF loudness purely linearly without coloring or muffled EQ cuts."""
    mid_vals = [rms(b["pcm"]) for b in on_bands if 5500.0 <= b["root"] <= 12500.0]
    if not mid_vals:
        mid_vals = [rms(b["pcm"]) for b in on_bands]
    ref_rms = float(np.median(mid_vals)) if mid_vals else target_on_rms
    g_on = float(np.clip(target_on_rms / max(ref_rms, 1e-4), 0.35, 3.5))

    for b in on_bands:
        scaled = b["pcm"].astype(np.float64) * g_on
        pk = float(np.max(np.abs(scaled)))
        if pk > 0.92:
            scaled *= 0.92 / pk
        b["pcm"] = scaled.astype(np.float32)

    off_mid_vals = [rms(b["pcm"]) for b in off_bands if 5500.0 <= b["root"] <= 12500.0]
    off_ref = float(np.median(off_mid_vals)) if off_mid_vals else ref_rms
    g_off = float(np.clip((target_on_rms * 0.90) / max(off_ref, 1e-4), 0.35, 3.5))
    for b in off_bands:
        scaled = b["pcm"].astype(np.float64) * g_off
        pk = float(np.max(np.abs(scaled)))
        if pk > 0.92:
            scaled *= 0.92 / pk
        b["pcm"] = scaled.astype(np.float32)
    return on_bands, off_bands


def derive_ext_layer_from_int(int_bands: list[dict], warm_body: bool = True) -> list[dict]:
    """Derives open-air chase exhaust EXT stems with minimal air-distance roll-off (preserves raw timbre)."""
    filters = [
        {"type": "highpass", "hz": 32.0, "q": 0.707},
        {"type": "peaking", "hz": 205.0, "db": 0.4 if warm_body else 0.0, "q": 0.75},
        {"type": "lowpass", "hz": 14800.0, "q": 0.707},
    ]
    out = []
    for b in int_bands:
        ext_pcm = apply_biquads(b["pcm"], filters)
        out.append(dict(b, pcm=ext_pcm))
    return out


def level_to_rms(audio: np.ndarray, target_rms: float, max_peak: float = 0.85,
                 max_boost: float = 3.2) -> np.ndarray:
    r = rms(audio)
    if r < 1e-6:
        return audio
    gain = min(target_rms / r, max_boost)
    y = audio.astype(np.float64) * gain
    pk = float(np.max(np.abs(y)))
    if pk > max_peak:
        y *= max_peak / pk
    return y.astype(np.float32)


def extract_best_trans(bank: ParsedFmodBank, default_root_mps: float = 55.0,
                       min_root_spd: float = 30.0) -> tuple[np.ndarray, float] | None:
    cands = []
    for t in bank.events.get("transmission", []):
        if t.param_name in ("drivetrain_speed", "speed") or t.ap == "speed_curve" or t.en >= 200.0:
            span = max(10.0, t.en - t.st)
            pcm = bank.decode_subsong_48k(t.sub_idx)
            if pcm is None or pcm.shape[0] < 4096:
                continue
            pcm = ensure_mono_or_stereo(pcm)
            if rms(pcm) < 0.008:
                continue
            x = pcm if pcm.ndim == 1 else 0.5 * (pcm[:, 0] + pcm[:, 1])
            nfft = min(len(x), 32768)
            sp = np.abs(np.fft.rfft(x[:nfft].astype(np.float64) * np.hanning(nfft))) ** 2
            fr = np.fft.rfftfreq(nfft, 1.0 / SAMPLE_RATE)
            tot = float(np.sum(sp)) + 1e-12
            cent = float(np.sum(fr * sp) / tot)
            e_whine = float(np.sum(sp[fr >= 550.0]) / tot)
            # Reject 60Hz rumble / wind impostors that would silence MGU-K whine after 1600Hz HPF
            if cent < 700.0 or e_whine < 0.35:
                continue
            r = rms(pcm)
            spd_bonus = 25.0 if 180.0 <= t.root_val <= 250.0 else 0.0
            score = span + spd_bonus + (30.0 if t.param_name in ("drivetrain_speed", "speed") else 0.0) + min(len(pcm) / SAMPLE_RATE, 15.0) + e_whine * 25.0
            cands.append((score, t, pcm, r))
    if not cands:
        return None
    cands.sort(key=lambda x: x[0], reverse=True)
    _, t, pcm, _ = cands[0]
    root_mps = (t.root_val / 3.6) if t.root_val >= min_root_spd else default_root_mps
    root_mps = max(root_mps, 38.0)
    return level_to_rms(trim_steady_loop(pcm, target_s=DEFAULT_LOOP_TARGET_S), 0.120, max_boost=5.5), float(root_mps)


def extract_oneshots(bank: ParsedFmodBank, ev_names: tuple[str, ...], max_count: int = 4,
                     target_rms: float = 0.048, max_s: float = 0.42, min_s: float = 0.015,
                     hp_hz: float = 38.0, max_peak: float = 0.48, max_boost: float = 3.2,
                     min_cent_hz: float = 0.0, param_names: tuple[str, ...] | None = None,
                     prefer_sub_ids: tuple[int, ...] | None = None) -> list[np.ndarray]:
    seen_subs = set()
    trigs = []
    for ev in ev_names:
        for t in bank.events.get(ev, []):
            if param_names and t.param_name not in param_names:
                continue
            if t.sub_idx not in seen_subs:
                seen_subs.add(t.sub_idx)
                trigs.append(t)
    if prefer_sub_ids:
        pref_set = set(prefer_sub_ids)
        trigs.sort(key=lambda t: (0 if t.sub_idx in pref_set else 1, prefer_sub_ids.index(t.sub_idx) if t.sub_idx in pref_set else t.sub_idx))
    out = []
    for t in trigs:
        if prefer_sub_ids is not None and t.sub_idx not in prefer_sub_ids:
            continue
        pcm = bank.decode_subsong_48k(t.sub_idx)
        if pcm is None:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        dur_s = pcm.shape[0] / SAMPLE_RATE
        if dur_s < min_s or dur_s > max_s:
            continue
        if min_cent_hz > 0.0 and _spectral_centroid_hz(pcm) < min_cent_hz:
            continue
        if hp_hz > 20.0:
            pcm = apply_biquads(pcm, [{"type": "highpass", "hz": hp_hz, "q": 0.707}])
        trimmed = trim_oneshot(pcm, max_s=max_s)
        if rms(trimmed) < 1e-4:
            continue
        out.append(level_to_rms(trimmed, target_rms, max_peak=max_peak, max_boost=max_boost))
        if len(out) >= max_count:
            return out
    return out


def extract_vrc_backfires(bank: ParsedFmodBank, max_count: int = 4,
                          target_rms: float = 0.060, max_s: float = 0.19,
                          hp_hz: float = 55.0, max_peak: float = 0.44) -> list[np.ndarray]:
    """Extracts crisp short exhaust backfire pops from VRC/W16 backfireEXT subsongs (ignoring 500_ Fiat booms)."""
    cands = []
    for si, smp in enumerate(bank.fsb.samples):
        nm = (smp.name or "").lower()
        if "backfireext" not in nm or "500_" in nm:
            continue
        dur_orig = smp.samples / max(1, smp.frequency)
        if dur_orig > 1.4:
            continue
        pcm = bank.decode_subsong_48k(si)
        if pcm is None:
            continue
        pcm = ensure_mono_or_stereo(pcm)
        mag = np.abs(pcm) if pcm.ndim == 1 else np.max(np.abs(pcm), axis=1)
        pk_idx = int(np.argmax(mag)) if mag.size else 0
        # Slice a tight burst centered around the main exhaust crack/thump impact
        pre = int(0.012 * SAMPLE_RATE)
        post = int((max_s - 0.020) * SAMPLE_RATE)
        i0 = max(0, pk_idx - pre)
        i1 = min(pcm.shape[0], pk_idx + post)
        burst = pcm[i0:i1]
        if burst.shape[0] < int(0.03 * SAMPLE_RATE):
            continue
        burst = apply_biquads(burst, [{"type": "highpass", "hz": hp_hz, "q": 0.707}])
        trimmed = trim_oneshot(burst, max_s=max_s)
        cands.append((dur_orig, si, level_to_rms(trimmed, target_rms, max_peak=max_peak, max_boost=3.2)))
    cands.sort(key=lambda x: (x[0], x[1]))
    return [c[2] for c in cands[:max_count]]


def extract_subsong_by_name(bank: ParsedFmodBank, keyword: str) -> np.ndarray | None:
    kw = keyword.lower()
    for si, smp in enumerate(bank.fsb.samples):
        if kw in (smp.name or "").lower():
            return bank.decode_subsong_48k(si)
    return None


def make_bov_from_flutter(flutter_pcm: np.ndarray) -> np.ndarray:
    """Shapes delicate 2026 turbo compressor flutter burst without sub-180Hz boom."""
    L = int(0.42 * SAMPLE_RATE)
    seg = flutter_pcm[:L].copy() if flutter_pcm.shape[0] >= L else np.resize(flutter_pcm, L if flutter_pcm.ndim == 1 else (L, 2))
    seg = apply_biquads(seg, [{"type": "highpass", "hz": 1400.0}, {"type": "lowpass", "hz": 6400.0}])
    tb = np.arange(L, dtype=np.float32) / SAMPLE_RATE
    env = sum(np.exp(-0.5 * ((tb - (0.025 + i * (0.052 + 0.008 * i))) / 0.016) ** 2) * (0.80 ** i) for i in range(5))
    env = np.clip(env, 0.0, 1.0) * np.exp(-tb / 0.24)
    # 4ms soft ramp at start
    att = int(0.004 * SAMPLE_RATE)
    env[:att] *= np.linspace(0.0, 1.0, att, dtype=np.float32)
    y = seg * (env[:, None] if seg.ndim == 2 else env)
    return level_to_rms(y, 0.048, max_peak=0.28, max_boost=2.4)


def make_mguk_from_trans(trans_pcm: np.ndarray, is_2026: bool) -> np.ndarray:
    """Derives clean electric MGU-K whine stem from straight-cut inverter/gear recording."""
    f = [
        {"type": "highpass", "hz": 1600.0},
        {"type": "lowpass", "hz": 6000.0},
        {"type": "peaking", "hz": 2700.0 if is_2026 else 2400.0, "db": 4.0, "q": 2.4},
    ]
    return level_to_rms(apply_biquads(trans_pcm, f), 0.090)


def encode_pcm16_bytes(pcm: np.ndarray) -> bytes:
    """Lossless 48 kHz 16-bit PCM payload ('PCM1' mono or 'PCM2' interleaved stereo)."""
    pcm = np.clip(pcm, -1.0, 1.0)
    if pcm.ndim == 2 and pcm.shape[1] == 2:
        arr = np.round(pcm * 32767.0).astype("<i2")
        return b"PCM2" + arr.tobytes()
    mono = pcm if pcm.ndim == 1 else pcm[:, 0]
    arr = np.round(mono * 32767.0).astype("<i2")
    return b"PCM1" + arr.tobytes()


def encode_vorbis_bytes(ffmpeg_bin: str, pcm: np.ndarray, sr: int = SAMPLE_RATE, q: float = OGG_QUALITY) -> bytes:
    pcm = np.clip(pcm, -1.0, 1.0)
    ch = 2 if (pcm.ndim == 2 and pcm.shape[1] == 2) else 1
    arr = (pcm * 32767.0).astype("<i2")
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tf_w:
        tmp_w = tf_w.name
    with tempfile.NamedTemporaryFile(suffix=".ogg", delete=False) as tf_o:
        tmp_o = tf_o.name
    try:
        with wave_open_write(tmp_w, ch, sr) as w:
            w.writeframes(arr.tobytes())
        subprocess.run(
            [ffmpeg_bin, "-hide_banner", "-loglevel", "error", "-y", "-i", tmp_w, "-c:a", "libvorbis", "-q:a", str(q), tmp_o],
            check=True,
        )
        return Path(tmp_o).read_bytes()
    finally:
        for p in (tmp_w, tmp_o):
            if os.path.exists(p):
                os.remove(p)


def wave_open_write(path: str, ch: int, sr: int):
    import wave
    w = wave.open(path, "wb")
    w.setnchannels(ch)
    w.setsampwidth(2)
    w.setframerate(sr)
    return w


def build_fsb5_vorbis_table(out_path: Path, ref_fsb5_dir: Path) -> None:
    sys.path.insert(0, str(ref_fsb5_dir))
    from fsb5 import vorbis_headers

    raw = b"".join(struct.pack("<II", k, len(v)) + v for k, v in sorted(vorbis_headers.lookup.items()))
    comp = zlib.compress(raw, level=9)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    header = struct.pack("<4sII", b"F5VT", len(vorbis_headers.lookup), len(raw))
    out_path.write_bytes(header + comp)
    print(f"Wrote {out_path} ({len(header) + len(comp)} B)")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mods-dir", type=Path, required=True, help="Directory holding unpacked user MOD packs")
    parser.add_argument("--repo-root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--out", type=Path, required=True, help="Output path for f1_pu_banks.aeng")
    parser.add_argument("--quality", type=float, default=OGG_QUALITY)
    parser.add_argument("--codec", choices=("pcm16", "vorbis"), default="pcm16",
                        help="Stem payload codec: lossless 16-bit PCM1/PCM2 (default) or Ogg Vorbis")
    args = parser.parse_args()

    ref_fsb5 = args.repo_root / "references/python-fsb5"
    build_fsb5_vorbis_table(args.repo_root / "app/src/main/assets/fsb5_vorbis_setups.zbin", ref_fsb5)

    M = args.mods_dir
    banks_cache: dict[Path, ParsedFmodBank] = {}

    def get_bank(rel: str) -> ParsedFmodBank:
        p = M / rel
        if not p.exists():
            raise FileNotFoundError(f"Missing required MOD bank: {p}")
        if p not in banks_cache:
            print(f"Loading FMOD bank: {rel} ({p.stat().st_size / 1048576:.2f} MiB)")
            banks_cache[p] = ParsedFmodBank(p, ref_fsb5)
        return banks_cache[p]

    fw47_cen = get_bank("f1_25_new/fw47/Williams_FW47_F1_25_Sound_v1.0/Centered/williams_fw47.bank")
    fw47_spl = get_bank("f1_25_new/fw47/Williams_FW47_F1_25_Sound_v1.0/Split/williams_fw47.bank")
    sf25_f25 = get_bank("f1_25_new/sf25_f25/Ferrari_SF25_F1_25_Sound_v1.0/ferrari_sf25.bank")
    rb21_f25 = get_bank("f1_25_new/rb21_f25/RB21_Honda_F1_25_Sound_v1.0/redbull_rb21.bank")
    mcl39_cen = get_bank("f1_25_new/mcl39_f25/McLaren_MCL39_F1_25_Sound_v1.0/Centered/mclaren_mcl39.bank")
    mcl39_spl = get_bank("f1_25_new/mcl39_f25/McLaren_MCL39_F1_25_Sound_v1.0/Split/mclaren_mcl39.bank")
    a525_cen = get_bank("f1_25_new/a525_f25/Alpine_A525_F1_25_Sound_v1.0/Centered/alpine_a525.bank")
    a525_spl = get_bank("f1_25_new/a525_f25/Alpine_A525_F1_25_Sound_v1.0/Split/alpine_a525.bank")
    fa26_merc = get_bank("vrc_fa26/payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/mercedes/mercedes_w17_f125.bank")
    fa26_ferr = get_bank("vrc_fa26/payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/ferrari/ferrari_sf26_f125.bank")
    fa26_rbr = get_bank("vrc_fa26/payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/red_bull/redbull_rb22_f125.bank")
    fa26_hon = get_bank("vrc_fa26/payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/aston_martin/aston_martin_amr26_f125.bank")
    fa26_aud = get_bank("vrc_fa26/payload/content/cars/vrc_formula_alpha_2026_csp/extension/data_override/audio/teams/audi/audi_r26_f125.bank")

    # Genuine transmission / gearbox whine stems & FA26 turbo / BOV flutter
    rb21_trans = extract_best_trans(rb21_f25, default_root_mps=61.1)
    fw47_trans = extract_split_gearbox_whine(fw47_spl, root_mps=54.0) or rb21_trans
    mcl39_trans = extract_split_gearbox_whine(mcl39_spl, root_mps=54.0) or rb21_trans
    a525_trans = extract_split_gearbox_whine(a525_spl, root_mps=54.0) or rb21_trans
    sf25_trans = rb21_trans

    shared_turbo_raw = extract_subsong_by_name(fa26_merc, "turbo")
    shared_turbo = (
        level_to_rms(
            apply_biquads(
                trim_steady_loop(shared_turbo_raw, target_s=DEFAULT_LOOP_TARGET_S),
                [{"type": "highpass", "hz": 650.0}, {"type": "lowpass", "hz": 4400.0, "q": 0.707}],
            ),
            0.068,
            max_peak=0.35,
            max_boost=2.4,
        )
        if shared_turbo_raw is not None
        else None
    )
    shared_flutter_raw = extract_subsong_by_name(fa26_merc, "flutter_4")
    shared_bov = make_bov_from_flutter(shared_flutter_raw) if shared_flutter_raw is not None else None

    raw_stems: list[tuple[int, int, int, int, float, float, float, float, float, float, np.ndarray]] = []
    pu_metas: list[tuple[float, float, float, float, float, float]] = []

    def add_layer(pu_id: int, view: int, role: int, bands: list[dict]) -> None:
        for b in bands:
            raw_stems.append((
                pu_id, view, role, int(b["flags"]), float(b["root"]), 1.0,
                float(b["w_min"]), float(b["w_fin"]), float(b["w_fout"]), float(b["w_max"]), b["pcm"],
            ))

    def add_aux(pu_id: int, trans: tuple[np.ndarray, float] | None, gear_up: list[np.ndarray],
                gear_dn: list[np.ndarray], pops: list[np.ndarray], is_2026: bool,
                limiter: tuple[np.ndarray, float] | None = None,
                add_turbo: bool = True, add_mguk: bool = True) -> None:
        if trans is not None:
            tr_pcm, tr_root = trans
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_TRANSMISSION, FLAG_LOOP, tr_root, 1.0, 0.0, 0.0, 0.0, 0.0, tr_pcm))
            if add_mguk:
                raw_stems.append((pu_id, VIEW_SHARED, ROLE_MGUK, FLAG_LOOP, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, make_mguk_from_trans(tr_pcm, is_2026)))
        if add_turbo and shared_turbo is not None:
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_TURBO, FLAG_LOOP, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, shared_turbo))
        if is_2026 and shared_bov is not None:
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_BOV, 0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, shared_bov))
        if limiter is not None:
            lim_pcm, lim_root = limiter
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_LIMITER, FLAG_LOOP, lim_root, 1.0, 0.0, 0.0, 0.0, 0.0, lim_pcm))
        for w in gear_up[:4]:
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_GEAR_UP, 0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, w))
        for w in gear_dn[:4]:
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_GEAR_DOWN, 0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, w))
        for w in pops[:6]:
            raw_stems.append((pu_id, VIEW_SHARED, ROLE_BACKFIRE, 0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, w))

    # Pre-extract crisp exhaust backfire & downshift impact libraries for authentic downshift bite
    merc_pops = extract_vrc_backfires(fa26_merc, max_count=4, target_rms=0.056, max_s=0.18, max_peak=0.42)
    ferr_pops = extract_vrc_backfires(fa26_ferr, max_count=4, target_rms=0.060, max_s=0.19, max_peak=0.44)
    rbr_pops  = extract_vrc_backfires(fa26_rbr,  max_count=4, target_rms=0.064, max_s=0.19, max_peak=0.45)
    aud_pops  = extract_vrc_backfires(fa26_aud,  max_count=4, target_rms=0.060, max_s=0.19, max_peak=0.44)

    # ── PU 0: 2023 Mercedes PU (Williams FW47 F1 25 coherent bus -> curated 8-anchor INT + shared) ──
    fw_off_raw = curate_smooth_anchors(extract_f125_coherent_layer(fw47_cen, False, preferred_buses=("4040bbad",), companion_buses=("d3d728f4",)), target_anchors=8)
    fw_on_raw  = curate_smooth_anchors(extract_f125_coherent_layer(fw47_cen, True,  preferred_buses=("84e71771",), companion_buses=("d30c0487", "2d017ea9")), target_anchors=8)
    fw_int_on, fw_int_off = normalize_layer_pair(fw_on_raw, fw_off_raw)
    fw_gear_up = extract_oneshots(fw47_cen, ("turbo",), max_count=4, target_rms=0.048, max_s=0.08, hp_hz=45.0, min_cent_hz=850.0, max_peak=0.38, max_boost=3.2, param_names=("gear",))
    fw_gear_dn = extract_oneshots(fw47_cen, ("gear_int",), max_count=1, target_rms=0.062, max_s=0.26, hp_hz=38.0, max_peak=0.44, max_boost=3.8)
    add_layer(0, VIEW_INT, ROLE_ENGINE_ON, fw_int_on)
    add_layer(0, VIEW_INT, ROLE_ENGINE_OFF, fw_int_off)
    add_aux(0, None, fw_gear_up, fw_gear_dn, merc_pops, False, add_turbo=False, add_mguk=False)
    pu_metas.append((3950.0, 11800.0, 12550.0, 12650.0, 0.36, 0.90))
    print(f"Built PU 0 (23_MERCEDES_FW47): int=({len(fw_int_on)}/{len(fw_int_off)}) up={len(fw_gear_up)} dn={len(fw_gear_dn)} pops={len(merc_pops)}")

    # ── PU 1: 2023 Ferrari PU (Ferrari SF25 F1 25 coherent bus -> curated 8-anchor INT + shared) ──
    sf_off_raw = curate_smooth_anchors(extract_f125_coherent_layer(sf25_f25, False, preferred_buses=("c6351209",), companion_buses=("7c3d54c0",)), target_anchors=8)
    sf_on_raw  = curate_smooth_anchors(extract_f125_coherent_layer(sf25_f25, True,  preferred_buses=("97b1b99d",), companion_buses=("1bfbca93",)), target_anchors=8)
    sf_int_on, sf_int_off = normalize_layer_pair(sf_on_raw, sf_off_raw)
    sf_gear_up = extract_oneshots(sf25_f25, ("turbo",), max_count=4, target_rms=0.048, max_s=0.10, hp_hz=45.0, min_cent_hz=1200.0, max_peak=0.38, max_boost=3.2, param_names=("gear",))
    sf_gear_dn = extract_oneshots(sf25_f25, ("gear_int",), max_count=4, target_rms=0.064, max_s=0.38, hp_hz=38.0, max_peak=0.44, max_boost=3.8)
    add_layer(1, VIEW_INT, ROLE_ENGINE_ON, sf_int_on)
    add_layer(1, VIEW_INT, ROLE_ENGINE_OFF, sf_int_off)
    add_aux(1, None, sf_gear_up, sf_gear_dn, ferr_pops, False, add_turbo=False, add_mguk=False)
    pu_metas.append((3950.0, 11800.0, 12550.0, 12650.0, 0.36, 0.90))
    print(f"Built PU 1 (23_FERRARI_SF25_F25): int=({len(sf_int_on)}/{len(sf_int_off)}) up={len(sf_gear_up)} dn={len(sf_gear_dn)} pops={len(ferr_pops)}")

    # ── PU 2: 2023 Honda RBPT PU (RB21 Honda F1 25 coherent bus -> curated 8-anchor + stutter thuds) ──
    rb_off_raw = curate_smooth_anchors(extract_f125_coherent_layer(rb21_f25, False, preferred_buses=("2b6244b0",)), target_anchors=8)
    rb_on_raw  = curate_smooth_anchors(extract_f125_coherent_layer(rb21_f25, True,  preferred_buses=("24166085",)), target_anchors=8)
    rb_int_on, rb_int_off = normalize_layer_pair(rb_on_raw, rb_off_raw)
    rb_gear_up  = extract_oneshots(rb21_f25, ("turbo",), max_count=4, target_rms=0.052, max_s=0.09, hp_hz=45.0, min_cent_hz=1200.0, max_peak=0.38, max_boost=3.2, param_names=("gear",))
    rb_ug_thuds = extract_oneshots(rb21_f25, ("turbo",), max_count=4, target_rms=0.068, max_s=0.06, min_s=0.020, hp_hz=35.0, max_peak=0.46, max_boost=4.0, param_names=("ug",))
    rb_pops     = (rb_ug_thuds[:3] + rbr_pops[:3])
    add_layer(2, VIEW_INT, ROLE_ENGINE_ON, rb_int_on)
    add_layer(2, VIEW_INT, ROLE_ENGINE_OFF, rb_int_off)
    add_aux(2, None, rb_gear_up, rb_ug_thuds, rb_pops, False, add_turbo=False, add_mguk=False)
    pu_metas.append((3950.0, 11800.0, 12550.0, 12650.0, 0.36, 0.90))
    print(f"Built PU 2 (23_HONDA_RB21_F25): int=({len(rb_int_on)}/{len(rb_int_off)}) up={len(rb_gear_up)} thuds={len(rb_ug_thuds)} pops={len(rb_pops)}")

    # ── PU 3: 2023 McLaren PU (MCL39 clean buses ffdc64c3/7ce2fb69, skipping screech/1s sub#40/#28/#65/#149/#197) ──
    mc_skip = (40, 28, 65, 149, 197)
    mc_off_raw = extract_f125_coherent_layer(mcl39_cen, False, preferred_buses=("886d2fe6",), companion_buses=("bbef0ab9",), skip_sub_ids=mc_skip)
    mc_on_bridged = bridge_missing_rungs(
        extract_f125_coherent_layer(mcl39_cen, True, preferred_buses=("ffdc64c3", "7ce2fb69"), companion_buses=("94ad7521", "ba9fdbb2", "5e2592c6"), skip_sub_ids=mc_skip),
        mc_off_raw,
        max_fill_rpm=6300.0,
    )
    mc_off_raw = curate_smooth_anchors(mc_off_raw, target_anchors=8)
    mc_on_raw  = curate_smooth_anchors(mc_on_bridged, target_anchors=8)
    mc_int_on, mc_int_off = normalize_layer_pair(mc_on_raw, mc_off_raw)
    mc_gear_up = extract_oneshots(mcl39_cen, ("turbo",), max_count=4, target_rms=0.048, max_s=0.08, hp_hz=45.0, max_peak=0.38, max_boost=3.2, param_names=("gear",))
    mc_gear_dn = extract_oneshots(mcl39_cen, ("gear_int",), max_count=3, target_rms=0.062, max_s=0.36, hp_hz=38.0, max_peak=0.44, max_boost=3.8)
    add_layer(3, VIEW_INT, ROLE_ENGINE_ON, mc_int_on)
    add_layer(3, VIEW_INT, ROLE_ENGINE_OFF, mc_int_off)
    add_aux(3, None, mc_gear_up, mc_gear_dn, merc_pops, False, add_turbo=False, add_mguk=False)
    pu_metas.append((3950.0, 11800.0, 12550.0, 12650.0, 0.36, 0.90))
    print(f"Built PU 3 (23_MCLAREN_MCL39_F25): int=({len(mc_int_on)}/{len(mc_int_off)}) up={len(mc_gear_up)} dn={len(mc_gear_dn)} pops={len(merc_pops)}")

    # ── PU 4: 2023 Renault PU (Alpine A525 F1 25 coherent Gear3 bus -> curated 8-anchor + dgh/gear_int) ──
    al_off_raw = curate_smooth_anchors(extract_f125_coherent_layer(a525_cen, False, preferred_buses=("1786ec8e",), companion_buses=("857fc445",)), target_anchors=8)
    al_on_raw  = curate_smooth_anchors(extract_f125_coherent_layer(a525_cen, True,  preferred_buses=("19bc4008",), companion_buses=("b60a617c",)), target_anchors=8)
    al_int_on, al_int_off = normalize_layer_pair(al_on_raw, al_off_raw)
    al_dgh     = extract_oneshots(a525_cen, ("turbo",), max_count=4, target_rms=0.052, max_s=0.16, hp_hz=45.0, max_peak=0.40, max_boost=3.4, param_names=("dgh",))
    al_gear_dn = extract_oneshots(a525_cen, ("gear_int",), max_count=1, target_rms=0.064, max_s=0.32, hp_hz=38.0, max_peak=0.44, max_boost=3.8) + al_dgh[:2]
    add_layer(4, VIEW_INT, ROLE_ENGINE_ON, al_int_on)
    add_layer(4, VIEW_INT, ROLE_ENGINE_OFF, al_int_off)
    add_aux(4, None, al_dgh, al_gear_dn, aud_pops, False, add_turbo=False, add_mguk=False)
    pu_metas.append((3950.0, 11800.0, 12550.0, 12650.0, 0.36, 0.90))
    print(f"Built PU 4 (23_RENAULT_A525_F25): int=({len(al_int_on)}/{len(al_int_off)}) up={len(al_dgh)} dn={len(al_gear_dn)} pops={len(aud_pops)}")

    # ── PU 5..9: 2026 Active Aero (VRC FA26 — FMOD-faithful wider windows, shared phase-locked idle, INT + shared) ──
    fa26_specs = [
        (5, "26_MERCEDES_W17", fa26_merc, 0.058, fw_gear_dn),
        (6, "26_FERRARI_SF26", fa26_ferr, 0.060, sf_gear_dn[:2]),
        (7, "26_REDBULL_RB22", fa26_rbr,  0.066, rb_ug_thuds[:3]),
        (8, "26_HONDA_AMR26",  fa26_hon,  0.064, rb_ug_thuds[:3]),
        (9, "26_AUDI_R26",     fa26_aud,  0.058, al_gear_dn[:2]),
    ]
    for pu_id, label, bank_obj, pop_rms, fa_dn in fa26_specs:
        on_raw  = extract_vrc_style_layer(bank_obj, "engine_int", True)
        off_raw = extract_vrc_style_layer(bank_obj, "engine_int", False)
        for arr in (on_raw, off_raw):
            for b in arr:
                if b["root"] <= 4300.0:
                    b["flags"] |= FLAG_SHARED_ON_OFF
            assign_vrc_fmod_windows(arr)
        int_on, int_off = normalize_layer_pair(on_raw, off_raw)
        lim = extract_vrc_limiter(bank_obj, "engine_int")
        fa_pops = extract_vrc_backfires(bank_obj, max_count=4, target_rms=pop_rms, max_s=0.19, max_peak=0.44)
        add_layer(pu_id, VIEW_INT, ROLE_ENGINE_ON, int_on)
        add_layer(pu_id, VIEW_INT, ROLE_ENGINE_OFF, int_off)
        add_aux(pu_id, rb21_trans, [], fa_dn, fa_pops, True, limiter=lim, add_turbo=True, add_mguk=True)
        pu_metas.append((4000.0, 11800.0, 12600.0, 12750.0, 0.36, 0.90))
        print(f"Built PU {pu_id} ({label}): int=({len(int_on)}/{len(int_off)}) dn={len(fa_dn)} pops={len(fa_pops)} lim={lim is not None}")

    if args.codec == "pcm16":
        print(f"\nPacking {len(raw_stems)} mono/stereo stems -> lossless PCM16 (48 kHz) ...")
        payloads = [encode_pcm16_bytes(s[10]) for s in raw_stems]
    else:
        print(f"\nEncoding {len(raw_stems)} mono/stereo stems -> Ogg Vorbis (q={args.quality}) ...")
        with ThreadPoolExecutor(max_workers=8) as pool:
            payloads = list(pool.map(lambda s: encode_vorbis_bytes("ffmpeg", s[10], SAMPLE_RATE, args.quality), raw_stems))

    # Write AENG v3
    args.out.parent.mkdir(parents=True, exist_ok=True)
    header_size = 24
    meta_bytes = bytearray()
    for m in pu_metas:
        meta_bytes.extend(struct.pack("<6f", *m))
    tbl_bytes = bytearray()
    payload_off = header_size + len(meta_bytes) + len(raw_stems) * 40
    cur_off = payload_off

    for stem, payload_b in zip(raw_stems, payloads):
        pu_id, view, role, flags, root_val, gain_scale, rmin, rfin, rfout, rmax, pcm = stem
        tbl_bytes.extend(
            struct.pack(
                "<BBBBffIIIffff",
                pu_id, view, role, flags, root_val, gain_scale,
                cur_off, len(payload_b), pcm.shape[0],
                rmin, rfin, rfout, rmax,
            )
        )
        cur_off += len(payload_b)

    file_hdr = struct.pack("<4sIIIII", AENG_MAGIC, AENG_VERSION, SAMPLE_RATE, len(pu_metas), len(raw_stems), len(pu_metas))
    args.out.write_bytes(file_hdr + bytes(meta_bytes) + bytes(tbl_bytes) + b"".join(payloads))
    mb = args.out.stat().st_size / 1048576.0
    print(f"Wrote AENG v{AENG_VERSION} -> {args.out}: {mb:.2f} MiB, {len(raw_stems)} stems across {len(pu_metas)} PUs.")
    if mb >= 195.0:
        raise RuntimeError(f"AENG size {mb:.2f} MiB exceeds 200 MB limit!")


if __name__ == "__main__":
    main()
