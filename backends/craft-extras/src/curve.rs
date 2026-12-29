//! Clip-local retiming. Sample absolute output boundaries so rounding never
//! accumulates across frames or drifts between picture and linked sound.

#[derive(Clone, Copy, Debug)]
pub struct Curve {
    // Positive for an initially fast clip, negative for a slow one.
    depth: f64,
    mirror: bool,
}

impl Curve {
    /// Strength is the deviation from 1×. At 0.75 speeds span 0.25×–1.75×.
    pub fn new(preset: &str, strength: f64) -> Result<Self, String> {
        if !(0.0..=0.95).contains(&strength) {
            return Err("Speed ramp strength must be between 0 and 0.95".into());
        }
        let (depth, mirror) = match preset {
            "slow_fast" => (-strength, false),
            "fast_slow" => (strength, false),
            "pulse" => (-strength, true),
            "dip" => (strength, true),
            _ => return Err("Unknown speed ramp curve".into()),
        };
        Ok(Self { depth, mirror })
    }

    /// Map an output tick offset to the corresponding source tick offset.
    /// Both endpoints are exact, including the exclusive clip end. The
    /// caller adds the media in-point after sampling.
    pub fn source_offset(&self, output_tick: i64, duration_ticks: i64) -> i64 {
        if output_tick <= 0 || duration_ticks <= 0 {
            return 0;
        }
        if output_tick >= duration_ticks {
            return duration_ticks;
        }

        // On a unit interval speed = 1 + depth * (1 - 2*smoothstep(t)).
        // Integrating gives t + depth * t*(1-t)*(1+t*(1-t)), so mean
        // speed is 1 and acceleration vanishes at both ends. Pulse and
        // dip join two mirrored intervals at the exact midpoint.
        let remaining = duration_ticks - output_tick;
        let near = output_tick.min(remaining) as f64;
        let t = near * if self.mirror { 2.0 } else { 1.0 } / duration_ticks as f64;
        let offset = (self.depth * near * (1.0 - t) * (1.0 + t * (1.0 - t))).round() as i64;
        // Round only the displacement to preserve exact symmetry even for
        // large tick counts. Its magnitude is bounded by the nearer end.
        if self.mirror && remaining < output_tick {
            output_tick - offset
        } else {
            output_tick + offset
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PRESETS: [&str; 4] = ["slow_fast", "fast_slow", "pulse", "dip"];

    #[test]
    fn rejects_invalid_parameters() {
        for strength in [-0.01, 0.951, f64::INFINITY, f64::NEG_INFINITY, f64::NAN] {
            assert!(Curve::new("pulse", strength).is_err());
        }
        assert!(Curve::new("unknown", 0.5).is_err());
    }

    #[test]
    fn endpoints_and_zero_strength_are_exact_even_beyond_f64_integer_precision() {
        for id in PRESETS {
            let curve = Curve::new(id, 0.95).unwrap();
            let flat = Curve::new(id, 0.0).unwrap();
            for length in [1, 101, 254_016_000_000, i64::MAX] {
                assert_eq!(curve.source_offset(i64::MIN, length), 0);
                assert_eq!(curve.source_offset(0, length), 0);
                assert_eq!(curve.source_offset(length, length), length);
                assert_eq!(curve.source_offset(i64::MAX, length), length);
                for tick in [1, length / 2, length - 1] {
                    assert_eq!(flat.source_offset(tick, length), tick);
                    assert!((0..=length).contains(&curve.source_offset(tick, length)));
                }
            }
        }
    }

    #[test]
    fn integrated_positions_distinguish_all_four_shapes() {
        // The integral of (1 - 2*smoothstep(t)) through t = 1/2 is 5/16.
        let at = |id: &str, tick| Curve::new(id, 0.75).unwrap().source_offset(tick, 128);
        assert_eq!(at("slow_fast", 64), 34);
        assert_eq!(at("fast_slow", 64), 94);
        assert_eq!([32, 64, 96].map(|t| at("pulse", t)), [17, 64, 111]);
        assert_eq!([32, 64, 96].map(|t| at("dip", t)), [47, 64, 81]);
    }

    #[test]
    fn every_frame_follows_the_continuous_speed_and_uses_the_whole_source() {
        // 59.94 fps, odd frame count so the midpoint falls inside a frame.
        let frame = 254_016_000_000_i64 * 1001 / 60_000;
        let frames = 1801;
        let length = frames * frame;
        for id in PRESETS {
            let curve = Curve::new(id, 0.95).unwrap();
            let mut consumed = 0;
            for i in 0..frames {
                let start = curve.source_offset(i * frame, length);
                let end = curve.source_offset((i + 1) * frame, length);
                assert!(end > start);
                consumed += end - start;

                // Independently compare the average speed of this frame
                // with analytic instantaneous speed at its midpoint.
                let t = (i as f64 + 0.5) / frames as f64;
                let phase = match id {
                    "slow_fast" => t,
                    "fast_slow" => 1.0 - t,
                    "pulse" => 1.0 - (2.0 * t - 1.0).abs(),
                    "dip" => (2.0 * t - 1.0).abs(),
                    _ => unreachable!(),
                };
                let expected = 0.05 + 1.9 * phase.powi(2) * (3.0 - 2.0 * phase);
                let actual = (end - start) as f64 / frame as f64;
                assert!((expected - actual).abs() < 0.000001, "{id} frame {i}");
            }
            assert_eq!(consumed, length);
        }
    }
}
