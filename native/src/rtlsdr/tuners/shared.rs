// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

//! kat-core's tuner drivers (rtl-sdr-rs, ported from librtlsdr) behind this driver's [Tuner].

pub use rtl_sdr_rs::tuners::{fc0012, fc0013, fc2580, TunerOps};

use super::super::device::Device;
use super::super::error::Result;
use super::super::nearest_gain;
use super::{Tuner, TunerGain, TunerInfo};

/// What Auto sets on a tuner that has no automatic gain: the nearest step to desktop KAT's default, 20 dB. Left
/// alone, an FC0012 would stay at the -4 dB it is initialised with, and nearly deaf.
pub const AUTO_GAIN_TENTHS_DB: i32 = 200;

/// A driver of kat-core's. All of them are zero-IF tuners.
#[derive(Debug)]
pub struct Shared<T: TunerOps> {
    ops: T,
    /// The last gain set (librtlsdr's `dev->gain`).
    gain: i32,
}

impl<T: TunerOps> Shared<T> {
    pub fn new(ops: T) -> Self {
        Shared { ops, gain: 0 }
    }
}

impl<T: TunerOps> Tuner for Shared<T> {
    fn init(&mut self, handle: &Device) -> Result<()> {
        Ok(self.ops.init(handle)?)
    }

    fn get_info(&self) -> Result<TunerInfo> {
        Ok(self.ops.info())
    }

    fn get_gains(&self) -> Result<Vec<i32>> {
        Ok(self.ops.gains().to_vec())
    }

    fn read_gain(&self, _handle: &Device) -> Result<i32> {
        Ok(self.gain)
    }

    fn set_gain(&mut self, handle: &Device, gain: TunerGain) -> Result<()> {
        let step = match gain {
            TunerGain::Auto if self.ops.has_auto_gain() => return Ok(self.ops.set_gain_mode(handle, false)?),
            TunerGain::Auto => nearest_gain(self.ops.gains(), AUTO_GAIN_TENTHS_DB),
            TunerGain::Manual(step) => step,
        };
        self.ops.set_gain_mode(handle, true)?;
        self.ops.set_gain(handle, step)?;
        self.gain = step;
        Ok(())
    }

    fn set_freq(&mut self, handle: &Device, freq: u32) -> Result<()> {
        Ok(self.ops.set_freq(handle, freq)?)
    }

    fn set_bandwidth(&mut self, handle: &Device, bw: u32, _rate: u32) -> Result<()> {
        Ok(self.ops.set_bw(handle, bw)?)
    }

    fn get_if_freq(&self) -> Result<u32> {
        Ok(0)
    }

    fn get_xtal_freq(&self) -> Result<u32> {
        Ok(self.ops.xtal())
    }

    fn set_xtal_freq(&mut self, freq: u32) -> Result<()> {
        self.ops.set_xtal(freq);
        Ok(())
    }

    fn exit(&mut self, handle: &Device) -> Result<()> {
        Ok(self.ops.exit(handle)?)
    }
}
