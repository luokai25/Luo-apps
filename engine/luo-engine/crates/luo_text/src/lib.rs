//! Bounded Unicode text inputs and backend-neutral shaping contracts.
//!
//! This crate does not implement UAX #9, grapheme segmentation, script
//! shaping, or font parsing. A future backend must implement those standards
//! and pass the validation boundary here before glyph output reaches layout.

use std::fmt;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TextLimits {
    pub max_utf8_bytes: usize,
    pub max_scalars: usize,
    pub max_glyphs: usize,
}

impl Default for TextLimits {
    fn default() -> Self {
        Self {
            max_utf8_bytes: 1_048_576,
            max_scalars: 262_144,
            max_glyphs: 1_000_000,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TextDirection {
    Auto,
    LeftToRight,
    RightToLeft,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TextRun {
    text: String,
    direction: TextDirection,
}

impl TextRun {
    pub fn new(
        text: impl Into<String>,
        direction: TextDirection,
        limits: TextLimits,
    ) -> Result<Self, TextError> {
        let text = text.into();
        if text.len() > limits.max_utf8_bytes {
            return Err(TextError::InputTooLarge {
                actual: text.len(),
                limit: limits.max_utf8_bytes,
            });
        }
        let scalar_count = text.chars().count();
        if scalar_count > limits.max_scalars {
            return Err(TextError::TooManyScalars {
                actual: scalar_count,
                limit: limits.max_scalars,
            });
        }
        Ok(Self { text, direction })
    }

    pub fn as_str(&self) -> &str {
        &self.text
    }
    pub fn direction(&self) -> TextDirection {
        self.direction
    }
    pub fn is_empty(&self) -> bool {
        self.text.is_empty()
    }
    pub fn scalar_count(&self) -> usize {
        self.text.chars().count()
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PositionedGlyph {
    pub glyph_id: u32,
    /// UTF-8 byte offset into the original TextRun.
    pub cluster: usize,
    pub x_advance: f32,
    pub y_advance: f32,
    pub x_offset: f32,
    pub y_offset: f32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ShapedText {
    glyphs: Vec<PositionedGlyph>,
}

pub const MAX_POSITION_VALUE: f32 = 1_000_000.0;

impl ShapedText {
    pub fn new(
        run: &TextRun,
        glyphs: Vec<PositionedGlyph>,
        limits: TextLimits,
    ) -> Result<Self, TextError> {
        if glyphs.len() > limits.max_glyphs {
            return Err(TextError::TooManyGlyphs {
                actual: glyphs.len(),
                limit: limits.max_glyphs,
            });
        }
        for glyph in &glyphs {
            if glyph.cluster >= run.as_str().len() || !run.as_str().is_char_boundary(glyph.cluster)
            {
                return Err(TextError::InvalidCluster(glyph.cluster));
            }
            if [
                glyph.x_advance,
                glyph.y_advance,
                glyph.x_offset,
                glyph.y_offset,
            ]
            .iter()
            .any(|v| !v.is_finite() || v.abs() > MAX_POSITION_VALUE)
            {
                return Err(TextError::InvalidGlyphPosition);
            }
        }
        Ok(Self { glyphs })
    }

    pub fn glyphs(&self) -> &[PositionedGlyph] {
        &self.glyphs
    }
    pub fn is_empty(&self) -> bool {
        self.glyphs.is_empty()
    }
}

/// Implementations must provide standards-compliant bidi, script itemization,
/// shaping, cluster mapping and fallback. Luo validates output bounds only.
pub trait TextShaper {
    type Error;
    fn shape(
        &self,
        run: &TextRun,
        limits: TextLimits,
    ) -> Result<ShapedText, ShapeError<Self::Error>>;
}

#[derive(Debug, PartialEq)]
pub enum ShapeError<E> {
    Backend(E),
    InvalidOutput(TextError),
}

impl<E: fmt::Display> fmt::Display for ShapeError<E> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Backend(error) => write!(f, "text shaping backend failed: {error}"),
            Self::InvalidOutput(error) => write!(f, "text shaping output rejected: {error}"),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TextError {
    InputTooLarge { actual: usize, limit: usize },
    TooManyScalars { actual: usize, limit: usize },
    TooManyGlyphs { actual: usize, limit: usize },
    InvalidCluster(usize),
    InvalidGlyphPosition,
}

impl fmt::Display for TextError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InputTooLarge { actual, limit } => {
                write!(f, "UTF-8 input is {actual} bytes; limit is {limit}")
            }
            Self::TooManyScalars { actual, limit } => {
                write!(f, "text has {actual} Unicode scalars; limit is {limit}")
            }
            Self::TooManyGlyphs { actual, limit } => {
                write!(f, "shaper returned {actual} glyphs; limit is {limit}")
            }
            Self::InvalidCluster(offset) => {
                write!(f, "glyph cluster {offset} is not a UTF-8 boundary")
            }
            Self::InvalidGlyphPosition => write!(f, "glyph position is non-finite or excessive"),
        }
    }
}
impl std::error::Error for TextError {}

#[cfg(test)]
mod tests {
    use super::*;
    fn limits() -> TextLimits {
        TextLimits {
            max_utf8_bytes: 32,
            max_scalars: 8,
            max_glyphs: 4,
        }
    }

    #[test]
    fn accepts_unicode_and_direction_intent() {
        let run = TextRun::new("مرحبا", TextDirection::RightToLeft, limits()).unwrap();
        assert_eq!(run.scalar_count(), 5);
        assert_eq!(run.direction(), TextDirection::RightToLeft);
    }

    #[test]
    fn rejects_oversized_utf8_input() {
        assert!(matches!(
            TextRun::new("a".repeat(33), TextDirection::Auto, limits()),
            Err(TextError::InputTooLarge { .. })
        ));
    }

    #[test]
    fn rejects_excessive_scalar_count() {
        assert!(matches!(
            TextRun::new("123456789", TextDirection::Auto, limits()),
            Err(TextError::TooManyScalars { .. })
        ));
    }

    #[test]
    fn validates_cluster_utf8_boundaries() {
        let run = TextRun::new("é", TextDirection::LeftToRight, limits()).unwrap();
        let glyph = PositionedGlyph {
            glyph_id: 7,
            cluster: 0,
            x_advance: 8.0,
            y_advance: 0.0,
            x_offset: 0.0,
            y_offset: 0.0,
        };
        assert!(ShapedText::new(&run, vec![glyph], limits()).is_ok());
        let invalid = PositionedGlyph {
            cluster: 1,
            ..glyph
        };
        assert_eq!(
            ShapedText::new(&run, vec![invalid], limits()),
            Err(TextError::InvalidCluster(1))
        );
    }

    #[test]
    fn rejects_non_finite_metrics() {
        let run = TextRun::new("x", TextDirection::Auto, limits()).unwrap();
        let glyph = PositionedGlyph {
            glyph_id: 1,
            cluster: 0,
            x_advance: f32::INFINITY,
            y_advance: 0.0,
            x_offset: 0.0,
            y_offset: 0.0,
        };
        assert_eq!(
            ShapedText::new(&run, vec![glyph], limits()),
            Err(TextError::InvalidGlyphPosition)
        );
    }

    #[test]
    fn caps_shaper_output() {
        let run = TextRun::new("x", TextDirection::Auto, limits()).unwrap();
        let glyph = PositionedGlyph {
            glyph_id: 1,
            cluster: 0,
            x_advance: 1.0,
            y_advance: 0.0,
            x_offset: 0.0,
            y_offset: 0.0,
        };
        assert_eq!(
            ShapedText::new(&run, vec![glyph; 5], limits()),
            Err(TextError::TooManyGlyphs {
                actual: 5,
                limit: 4
            })
        );
    }
}
