//! One-time authoring source for Hearth's original "Daybreak" demo cue.
//! Run rustc -O scripts/author-daybreak.rs -o build/daybreak, then build/daybreak
//! from the repo root. This takes no audio input and is never linked into the app.
use std::{f64::consts::TAU, io::Write};

const RATE: usize = 24_000;
const BEAT: f64 = 0.60;

fn hz(n: i32) -> f64 {
    440.0 * 2.0f64.powf((n - 69) as f64 / 12.0)
}

fn pluck(n: i32, t: f64) -> f64 {
    if t < 0.0 || t > 2.0 {
        return 0.0;
    }
    let p = TAU * hz(n) * t;
    let attack = 1.0 - (-t * 250.0).exp();
    let timbre = (p + 0.8 * (2.0 * p).sin() * (-t * 13.0).exp()).sin() + 0.19 * (p * 2.002).sin();
    attack * (-t * 5.6).exp() * timbre
}

fn main() -> std::io::Result<()> {
    let chords = [
        [38, 54, 57, 61, 64],
        [45, 52, 56, 59, 61],
        [40, 52, 56, 59, 66],
        [42, 52, 57, 61, 68],
    ];
    let melody = [
        76, 0, 73, 0, 69, 71, 0, 73, 71, 0, 0, 68, 69, 0, 64, 0, 66, 0, 71, 0, 76, 0, 78, 76, 73,
        0, 69, 0, 68, 0, 0, 0,
    ];
    let mut samples = vec![0.0; RATE * 20];
    let mut seed = 0x47a927u32;
    let mut prev = 0.0;
    for (i, out) in samples.iter_mut().enumerate() {
        let t = i as f64 / RATE as f64;
        let beat = (t / BEAT).floor() as usize;
        let a = t - beat as f64 * BEAT;
        let chord = chords[(beat / 4) % 4];
        // Gentle side-chained pad with a slightly detuned upper voice.
        let pad = (0.48 + 0.52 * (1.0 - (-a * 10.0).exp()))
            * (1.0 - (-((beat % 4) as f64 * BEAT + a) * 14.0).exp())
            * (((4 - beat % 4) as f64 * BEAT - a) * 10.0).clamp(0., 1.);
        let mut v = 0.0;
        for &n in &chord[1..] {
            let p = TAU * hz(n) * t;
            v += 0.044 * pad * (p.sin() + 0.52 * (p * 1.003).sin());
        }
        let b = TAU * hz(chord[0]) * a;
        v += 0.26
            * (b.sin() + 0.24 * (2.0 * b).sin())
            * (1.0 - (-a * 75.0).exp())
            * (-a * 4.0).exp()
            * ((BEAT - a) * 65.).min(1.);
        for offset in 0..=6 {
            let step = (t * 2.0 / BEAT) as i32 - offset;
            if step < 0 {
                continue;
            }
            let elapsed = t - step as f64 * BEAT / 2.0;
            let note = melody[step as usize % melody.len()];
            if note > 0 {
                v += 0.21 * pluck(note, elapsed)
                    + 0.067 * pluck(note, elapsed - 0.45)
                    + 0.035 * pluck(note, elapsed - 0.9);
            }
        }
        seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
        let noise = seed as f64 / u32::MAX as f64 - 0.5;
        let air = noise - prev;
        prev = noise;
        // Warm kick, brushed offbeat and a dry backbeat.
        let kick = TAU * (52. * a + 1.94 * (1.0 - (-a * 47.0).exp()));
        v += 0.40 * kick.sin() * (-a * 14.).exp();
        if beat % 2 == 1 {
            v += (-a * 29.).exp() * (0.31 * noise + 0.12 * (TAU * 190. * a).sin());
        }
        if a >= 0.30 {
            v += 0.115 * air * (-(a - 0.30) * 43.).exp();
        }
        if beat >= 8 && beat < 24 {
            v += 0.058 * air * (-(a % 0.15) * 85.).exp();
        }
        for cut in [2.4, 5.4, 10.2, 13.8] {
            let dt = t - cut;
            if dt.abs() < 0.38 {
                v += 0.068 * noise * (1. - dt.abs() / 0.38).powi(3);
            }
            v += 0.12 * pluck(81, dt) + 0.053 * pluck(88, dt - 0.065);
        }
        *out = (v * 1.45).tanh() * (t * 150.).min(1.) * ((20. - t) * 3.).min(1.);
    }
    let size = (samples.len() * 2) as u32;
    let mut f = std::fs::File::create("app/src/main/assets/brag/daybreak.wav")?;
    f.write_all(b"RIFF")?;
    f.write_all(&(size + 36).to_le_bytes())?;
    f.write_all(b"WAVEfmt ")?;
    for x in [16u32, 0x00010001, RATE as u32, 2 * RATE as u32, 0x00100002] {
        f.write_all(&x.to_le_bytes())?;
    }
    f.write_all(b"data")?;
    f.write_all(&size.to_le_bytes())?;
    let mut writer = std::io::BufWriter::new(f);
    for y in samples {
        writer.write_all(&((y * 28500.) as i16).to_le_bytes())?;
    }
    writer.flush()
}
