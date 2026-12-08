#![forbid(unsafe_code)]

//! Host-only proof of concept for the selected Luo Mail MLS candidate.
//!
//! This crate intentionally contains no production integration, network transport,
//! account credentials, Android JNI, or persistent user keys. Its tests exercise
//! a two-client OpenMLS exchange with ephemeral test identities only.

#[cfg(test)]
mod tests;
