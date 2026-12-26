English | [简体中文](README.zh-CN.md)

<p align="center"><img src="docs/social-preview.png" width="120" alt="bobo · Sound Insulation Test"></p>

# bobo · Sound Insulation Test

Turn a phone or Mac into an acoustic signal generator and oscilloscope: transmit test tones, receive and lock-in analyze them to measure sound insulation and inspect acoustic signals. Supports Android and macOS (Apple Silicon).

| Transmit TX | Receive RX |
| --- | --- |
| <img src="docs/screenshot-tx.png" width="233" alt="Transmit TX"> | <img src="docs/screenshot-rx.png" width="233" alt="Receive RX"> |

## Uses

- **Sound insulation testing**: automatically record a stable baseline and compare level differences (Δ dB) before/after insulation or across positions
- **Acoustic experiments & teaching**: transmit a single-frequency tone and observe the recovered sine, triangle, square, or sawtooth waveform
- **Audio device testing**: quick checks for speakers, microphones, headphones, room noise, low-frequency hum, etc.
- **Single-device loopback**: transmit and receive on one device to verify quickly or compare isolation

## Features

- **Transmit TX**: 20–20000 Hz, sine/triangle/square/sawtooth; custom or preset frequency; amplitude 0–100%; default `Sine / 1024 Hz / 50%`
- **Receive RX**: microphone lock-in receiver; automatically detects frequency and waveform with confidence, or manual selection; fully automatic by default
- **Loopback LOOP**: transmit and receive simultaneously on one device; top controls set transmit parameters manually, bottom scope auto-detects receive frequency and waveform; default `Sine / 1024 Hz / 30%`
- **Dual-axis scope**: left axis shows recovered waveform (FS), right axis shows dBFS level trend; trend window 15 s–24 h
- **Insulation baseline**: automatically records the first stable window as baseline, supports manual input, clear, and reset; dashed lines and readouts show real-time `Δ dB`
- **Stability check**: shows "Locked" when amplitude peak-to-peak variation ≤1.2 dB and phase residual ≤5° over the last 16 readings
- **Language**: Chinese / English, follows system by default; the top-right switch cross-displays the other language
- **No saved data**: no settings or history are stored; every launch starts from defaults (TX `Sine / 1024 Hz / 50%`, RX fully automatic, language follows system)
- **Local processing**: audio is analyzed in real time on-device; never uploaded or stored

Supported platforms: Android 8.0+ (`com.bobo.app`) and macOS 11+ Apple Silicon (arm64).
