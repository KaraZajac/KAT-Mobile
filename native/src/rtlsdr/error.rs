// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.

use std::{error, fmt, result};

/// A result of a function that may return an [`RtlsdrError`].
pub type Result<T> = result::Result<T, RtlsdrError>;

#[derive(Debug)]
pub enum RtlsdrError {
    Usb(String),
    Timeout,
    RtlsdrErr(String),
    /// No tuner there is a driver for answered on the dongle's I2C bus; what did answer: the address and the
    /// byte read.
    UnknownTuner(Vec<(u8, u8)>),
}

impl RtlsdrError {
    /// Returns true when the underlying USB transfer timed out.
    pub fn is_timeout(&self) -> bool {
        matches!(self, RtlsdrError::Timeout)
    }
}

impl fmt::Display for RtlsdrError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            RtlsdrError::Usb(err) => f.write_str(err),
            RtlsdrError::Timeout => f.write_str("USB transfer timed out"),
            RtlsdrError::RtlsdrErr(err) => f.write_str(err),
            RtlsdrError::UnknownTuner(heard) => {
                f.write_str("No supported tuner found. ")?;
                if heard.is_empty() {
                    f.write_str("No tuner chip answered: check the OTG cable and power supply, and plug the dongle in again. ")?;
                } else {
                    let chips: Vec<String> = heard.iter().map(|(addr, val)| format!("{addr:#04x}: {val:#04x}")).collect();
                    write!(f, "A chip answered that KAT does not know ({}). ", chips.join(", "))?;
                }
                f.write_str("KAT Mobile reads dongles with an R820T, R820T2, R828D, E4000, FC0012, FC0013 or FC2580 tuner.")
            }
        }
    }
}

impl From<String> for RtlsdrError {
    fn from(e: String) -> Self {
        RtlsdrError::RtlsdrErr(e)
    }
}

/// Between this driver and the tuner drivers it shares with desktop KAT: the message is what there is.
impl From<rtl_sdr_rs::error::RtlsdrError> for RtlsdrError {
    fn from(e: rtl_sdr_rs::error::RtlsdrError) -> Self {
        RtlsdrError::RtlsdrErr(e.to_string())
    }
}

impl From<RtlsdrError> for rtl_sdr_rs::error::RtlsdrError {
    fn from(e: RtlsdrError) -> Self {
        rtl_sdr_rs::error::RtlsdrError::RtlsdrErr(e.to_string())
    }
}

impl error::Error for RtlsdrError {}
