//! Bounded SFNT directory validation. This is not a complete font parser.

use std::collections::HashSet;
use std::fmt;
use std::sync::Arc;

pub const MAX_FONT_BYTES: usize = 32 * 1024 * 1024;
pub const MAX_TABLES: usize = 256;
const SFNT_HEADER_SIZE: usize = 12;
const TABLE_RECORD_SIZE: usize = 16;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SfntFlavor { TrueType, CffOpenType }

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TableRecord {
    pub tag: [u8; 4],
    pub checksum: u32,
    pub offset: usize,
    pub length: usize,
}

#[derive(Debug, Clone)]
pub struct FontData {
    bytes: Arc<[u8]>,
    flavor: SfntFlavor,
    tables: Vec<TableRecord>,
}

impl FontData {
    /// Validates a single-face SFNT directory before exposing table slices.
    /// TTC collections and WOFF/WOFF2 containers are intentionally unsupported.
    pub fn from_bytes(bytes: impl Into<Arc<[u8]>>) -> Result<Self, FontError> {
        let bytes = bytes.into();
        if bytes.len() > MAX_FONT_BYTES {
            return Err(FontError::FontTooLarge { actual: bytes.len(), limit: MAX_FONT_BYTES });
        }
        if bytes.len() < SFNT_HEADER_SIZE {
            return Err(FontError::TruncatedHeader);
        }

        let flavor = match &bytes[0..4] {
            [0x00, 0x01, 0x00, 0x00] | b"true" => SfntFlavor::TrueType,
            b"OTTO" => SfntFlavor::CffOpenType,
            b"ttcf" => return Err(FontError::UnsupportedContainer),
            b"wOFF" | b"wOF2" => return Err(FontError::UnsupportedContainer),
            _ => return Err(FontError::InvalidSignature),
        };

        let table_count = read_u16(&bytes, 4)? as usize;
        if table_count == 0 {
            return Err(FontError::EmptyDirectory);
        }
        if table_count > MAX_TABLES {
            return Err(FontError::TooManyTables { actual: table_count, limit: MAX_TABLES });
        }

        let directory_end = SFNT_HEADER_SIZE
            .checked_add(table_count.checked_mul(TABLE_RECORD_SIZE).ok_or(FontError::OffsetOverflow)?)
            .ok_or(FontError::OffsetOverflow)?;
        if directory_end > bytes.len() {
            return Err(FontError::TruncatedDirectory);
        }

        let mut tags = HashSet::with_capacity(table_count);
        let mut tables = Vec::with_capacity(table_count);
        for index in 0..table_count {
            let start = SFNT_HEADER_SIZE + index * TABLE_RECORD_SIZE;
            let tag: [u8; 4] = bytes[start..start + 4].try_into().map_err(|_| FontError::TruncatedDirectory)?;
            if !tags.insert(tag) {
                return Err(FontError::DuplicateTableTag(tag));
            }
            let checksum = read_u32(&bytes, start + 4)?;
            let offset = read_u32(&bytes, start + 8)? as usize;
            let length = read_u32(&bytes, start + 12)? as usize;
            let end = offset.checked_add(length).ok_or(FontError::OffsetOverflow)?;
            if offset < directory_end || end > bytes.len() {
                return Err(FontError::TableOutOfBounds { tag });
            }
            tables.push(TableRecord { tag, checksum, offset, length });
        }

        Ok(Self { bytes, flavor, tables })
    }

    pub fn flavor(&self) -> SfntFlavor { self.flavor }
    pub fn tables(&self) -> &[TableRecord] { &self.tables }

    pub fn table(&self, tag: [u8; 4]) -> Option<&[u8]> {
        let record = self.tables.iter().find(|record| record.tag == tag)?;
        self.bytes.get(record.offset..record.offset.checked_add(record.length)?)
    }

    pub fn byte_len(&self) -> usize { self.bytes.len() }
}

fn read_u16(bytes: &[u8], offset: usize) -> Result<u16, FontError> {
    let slice = bytes.get(offset..offset.checked_add(2).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::TruncatedDirectory)?;
    Ok(u16::from_be_bytes([slice[0], slice[1]]))
}

fn read_u32(bytes: &[u8], offset: usize) -> Result<u32, FontError> {
    let slice = bytes.get(offset..offset.checked_add(4).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::TruncatedDirectory)?;
    Ok(u32::from_be_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum FontError {
    FontTooLarge { actual: usize, limit: usize },
    TruncatedHeader,
    InvalidSignature,
    UnsupportedContainer,
    EmptyDirectory,
    TooManyTables { actual: usize, limit: usize },
    TruncatedDirectory,
    OffsetOverflow,
    DuplicateTableTag([u8; 4]),
    TableOutOfBounds { tag: [u8; 4] },
}

impl fmt::Display for FontError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::FontTooLarge { actual, limit } => write!(f, "font is {actual} bytes; limit is {limit}"),
            Self::TruncatedHeader => write!(f, "font header is truncated"),
            Self::InvalidSignature => write!(f, "unsupported or invalid SFNT signature"),
            Self::UnsupportedContainer => write!(f, "font container is not supported yet"),
            Self::EmptyDirectory => write!(f, "font has no table records"),
            Self::TooManyTables { actual, limit } => write!(f, "font has {actual} tables; limit is {limit}"),
            Self::TruncatedDirectory => write!(f, "font table directory is truncated"),
            Self::OffsetOverflow => write!(f, "font table offset arithmetic overflowed"),
            Self::DuplicateTableTag(tag) => write!(f, "duplicate font table tag: {:?}", tag),
            Self::TableOutOfBounds { tag } => write!(f, "font table is outside the input: {:?}", tag),
        }
    }
}
impl std::error::Error for FontError {}

#[cfg(test)]
mod tests {
    use super::*;

    fn minimal_font() -> Vec<u8> {
        let mut bytes = vec![0u8; 12 + 16 + 4];
        bytes[0..4].copy_from_slice(&[0, 1, 0, 0]);
        bytes[4..6].copy_from_slice(&1u16.to_be_bytes());
        bytes[12..16].copy_from_slice(b"name");
        bytes[16..20].copy_from_slice(&0x12345678u32.to_be_bytes());
        bytes[20..24].copy_from_slice(&28u32.to_be_bytes());
        bytes[24..28].copy_from_slice(&4u32.to_be_bytes());
        bytes[28..32].copy_from_slice(b"test");
        bytes
    }

    #[test]
    fn accepts_bounded_sfnt_directory_and_returns_table_slice() {
        let font = FontData::from_bytes(minimal_font()).unwrap();
        assert_eq!(font.flavor(), SfntFlavor::TrueType);
        assert_eq!(font.table(*b"name"), Some(&b"test"[..]));
    }

    #[test]
    fn rejects_truncated_header_and_directory() {
        assert_eq!(FontData::from_bytes(vec![0; 8]).unwrap_err(), FontError::TruncatedHeader);
        let mut bytes = minimal_font();
        bytes.truncate(20);
        assert_eq!(FontData::from_bytes(bytes).unwrap_err(), FontError::TruncatedDirectory);
    }

    #[test]
    fn rejects_unsupported_containers() {
        let mut bytes = minimal_font();
        bytes[0..4].copy_from_slice(b"wOF2");
        assert_eq!(FontData::from_bytes(bytes).unwrap_err(), FontError::UnsupportedContainer);
    }

    #[test]
    fn rejects_table_ranges_outside_input() {
        let mut bytes = minimal_font();
        bytes[20..24].copy_from_slice(&u32::MAX.to_be_bytes());
        assert!(matches!(FontData::from_bytes(bytes), Err(FontError::TableOutOfBounds { .. })));
    }

    #[test]
    fn rejects_duplicate_tags() {
        let mut bytes = vec![0u8; 12 + 32];
        bytes[0..4].copy_from_slice(b"OTTO");
        bytes[4..6].copy_from_slice(&2u16.to_be_bytes());
        bytes[12..16].copy_from_slice(b"name");
        bytes[20..24].copy_from_slice(&44u32.to_be_bytes());
        bytes[24..28].copy_from_slice(&0u32.to_be_bytes());
        bytes[28..32].copy_from_slice(b"name");
        bytes[36..40].copy_from_slice(&44u32.to_be_bytes());
        bytes[40..44].copy_from_slice(&0u32.to_be_bytes());
        assert_eq!(FontData::from_bytes(bytes).unwrap_err(), FontError::DuplicateTableTag(*b"name"));
    }

    #[test]
    fn rejects_zero_and_excessive_table_counts() {
        let mut bytes = minimal_font();
        bytes[4..6].copy_from_slice(&0u16.to_be_bytes());
        assert_eq!(FontData::from_bytes(bytes).unwrap_err(), FontError::EmptyDirectory);
        let mut bytes = minimal_font();
        bytes[4..6].copy_from_slice(&257u16.to_be_bytes());
        assert!(matches!(FontData::from_bytes(bytes), Err(FontError::TooManyTables { .. })));
    }
}
