//! Bounded SFNT directory validation. This is not a complete font parser.

use std::collections::HashSet;
use std::fmt;
use std::sync::Arc;

pub const MAX_FONT_BYTES: usize = 32 * 1024 * 1024;
pub const MAX_TABLES: usize = 256;
const SFNT_HEADER_SIZE: usize = 12;
const TABLE_RECORD_SIZE: usize = 16;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SfntFlavor {
    TrueType,
    CffOpenType,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TableRecord {
    pub tag: [u8; 4],
    pub checksum: u32,
    pub offset: usize,
    pub length: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct FontMetadata {
    pub units_per_em: u16,
    pub glyph_count: u16,
    pub horizontal_metric_count: u16,
    pub cmap_encoding_count: u16,
    pub loca_format: Option<i16>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct GlyphPoint {
    pub x: i32,
    pub y: i32,
    pub on_curve: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PathCommand {
    MoveTo {
        x: i32,
        y: i32,
    },
    LineTo {
        x: i32,
        y: i32,
    },
    QuadraticTo {
        control_x: i32,
        control_y: i32,
        x: i32,
        y: i32,
    },
    Close,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct GlyphOutline {
    /// Original decoded points grouped by contour.
    pub contours: Vec<Vec<GlyphPoint>>,
    /// Closed path commands; quadratic segments retain their off-curve control points.
    pub commands: Vec<PathCommand>,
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
            return Err(FontError::FontTooLarge {
                actual: bytes.len(),
                limit: MAX_FONT_BYTES,
            });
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
            return Err(FontError::TooManyTables {
                actual: table_count,
                limit: MAX_TABLES,
            });
        }

        let directory_end = SFNT_HEADER_SIZE
            .checked_add(
                table_count
                    .checked_mul(TABLE_RECORD_SIZE)
                    .ok_or(FontError::OffsetOverflow)?,
            )
            .ok_or(FontError::OffsetOverflow)?;
        if directory_end > bytes.len() {
            return Err(FontError::TruncatedDirectory);
        }

        let mut tags = HashSet::with_capacity(table_count);
        let mut tables = Vec::with_capacity(table_count);
        for index in 0..table_count {
            let start = SFNT_HEADER_SIZE + index * TABLE_RECORD_SIZE;
            let tag: [u8; 4] = bytes[start..start + 4]
                .try_into()
                .map_err(|_| FontError::TruncatedDirectory)?;
            if !tags.insert(tag) {
                return Err(FontError::DuplicateTableTag(tag));
            }
            let checksum = read_u32(&bytes, start + 4)?;
            let offset = read_u32(&bytes, start + 8)? as usize;
            let length = read_u32(&bytes, start + 12)? as usize;
            let end = offset
                .checked_add(length)
                .ok_or(FontError::OffsetOverflow)?;
            if offset < directory_end || end > bytes.len() {
                return Err(FontError::TableOutOfBounds { tag });
            }
            tables.push(TableRecord {
                tag,
                checksum,
                offset,
                length,
            });
        }

        let mut ranges: Vec<_> = tables
            .iter()
            .filter(|table| table.length > 0)
            .map(|table| (table.offset, table.offset + table.length, table.tag))
            .collect();
        ranges.sort_unstable_by_key(|range| range.0);
        for pair in ranges.windows(2) {
            if pair[0].1 > pair[1].0 {
                return Err(FontError::OverlappingTables {
                    first: pair[0].2,
                    second: pair[1].2,
                });
            }
        }

        Ok(Self {
            bytes,
            flavor,
            tables,
        })
    }

    pub fn flavor(&self) -> SfntFlavor {
        self.flavor
    }
    pub fn tables(&self) -> &[TableRecord] {
        &self.tables
    }

    pub fn table(&self, tag: [u8; 4]) -> Option<&[u8]> {
        let record = self.tables.iter().find(|record| record.tag == tag)?;
        self.bytes
            .get(record.offset..record.offset.checked_add(record.length)?)
    }

    /// Validates the common metrics and character-map tables needed before
    /// a shaping backend is allowed to consume this font.
    ///
    /// This is deliberately not a complete OpenType validator: cmap subtable
    /// semantics, checksums, outlines, hinting, and variation data are not parsed.
    pub fn validate_core_tables(&self) -> Result<FontMetadata, FontError> {
        let head = self
            .table(*b"head")
            .ok_or(FontError::MissingRequiredTable(*b"head"))?;
        if head.len() < 54 {
            return Err(FontError::InvalidCoreTable(*b"head"));
        }
        if read_u32(head, 12)? != 0x5F0F3CF5 {
            return Err(FontError::InvalidCoreTable(*b"head"));
        }
        let units_per_em = read_u16(head, 18)?;
        if !(16..=16_384).contains(&units_per_em) {
            return Err(FontError::InvalidCoreTable(*b"head"));
        }

        let maxp = self
            .table(*b"maxp")
            .ok_or(FontError::MissingRequiredTable(*b"maxp"))?;
        if maxp.len() < 6 {
            return Err(FontError::InvalidCoreTable(*b"maxp"));
        }
        let glyph_count = read_u16(maxp, 4)?;
        if glyph_count == 0 {
            return Err(FontError::InvalidCoreTable(*b"maxp"));
        }

        let hhea = self
            .table(*b"hhea")
            .ok_or(FontError::MissingRequiredTable(*b"hhea"))?;
        if hhea.len() < 36 {
            return Err(FontError::InvalidCoreTable(*b"hhea"));
        }
        let horizontal_metric_count = read_u16(hhea, 34)?;
        if horizontal_metric_count == 0 || horizontal_metric_count > glyph_count {
            return Err(FontError::InvalidCoreTable(*b"hhea"));
        }
        let hmtx = self
            .table(*b"hmtx")
            .ok_or(FontError::MissingRequiredTable(*b"hmtx"))?;
        let required_hmtx = usize::from(horizontal_metric_count)
            .checked_mul(4)
            .and_then(|n| {
                n.checked_add(usize::from(glyph_count - horizontal_metric_count).checked_mul(2)?)
            })
            .ok_or(FontError::OffsetOverflow)?;
        if hmtx.len() < required_hmtx {
            return Err(FontError::InvalidCoreTable(*b"hmtx"));
        }

        let cmap = self
            .table(*b"cmap")
            .ok_or(FontError::MissingRequiredTable(*b"cmap"))?;
        if cmap.len() < 4 || read_u16(cmap, 0)? != 0 {
            return Err(FontError::InvalidCoreTable(*b"cmap"));
        }
        let cmap_encoding_count = read_u16(cmap, 2)?;
        if cmap_encoding_count == 0 {
            return Err(FontError::InvalidCoreTable(*b"cmap"));
        }
        let records_end = 4usize
            .checked_add(
                usize::from(cmap_encoding_count)
                    .checked_mul(8)
                    .ok_or(FontError::OffsetOverflow)?,
            )
            .ok_or(FontError::OffsetOverflow)?;
        if records_end > cmap.len() {
            return Err(FontError::InvalidCoreTable(*b"cmap"));
        }
        for index in 0..usize::from(cmap_encoding_count) {
            let record = 4 + index * 8;
            let subtable_offset = usize::try_from(read_u32(cmap, record + 4)?)
                .map_err(|_| FontError::OffsetOverflow)?;
            if subtable_offset < records_end {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            validate_cmap_subtable(cmap, subtable_offset, glyph_count)?;
        }

        let loca_format = if self.flavor == SfntFlavor::TrueType {
            let loca_format = read_i16(head, 50)?;
            if loca_format != 0 && loca_format != 1 {
                return Err(FontError::InvalidCoreTable(*b"head"));
            }
            let loca = self
                .table(*b"loca")
                .ok_or(FontError::MissingRequiredTable(*b"loca"))?;
            let glyf = self
                .table(*b"glyf")
                .ok_or(FontError::MissingRequiredTable(*b"glyf"))?;
            let entry_size = if loca_format == 0 { 2usize } else { 4usize };
            let required = usize::from(glyph_count)
                .checked_add(1)
                .and_then(|count| count.checked_mul(entry_size))
                .ok_or(FontError::OffsetOverflow)?;
            if loca.len() < required {
                return Err(FontError::InvalidCoreTable(*b"loca"));
            }
            let mut offsets = Vec::with_capacity(usize::from(glyph_count) + 1);
            let mut previous = 0usize;
            for index in 0..=usize::from(glyph_count) {
                let raw = if loca_format == 0 {
                    usize::from(read_u16(loca, index * 2)?)
                        .checked_mul(2)
                        .ok_or(FontError::OffsetOverflow)?
                } else {
                    usize::try_from(read_u32(loca, index * 4)?)
                        .map_err(|_| FontError::OffsetOverflow)?
                };
                if raw < previous || raw > glyf.len() {
                    return Err(FontError::InvalidCoreTable(*b"loca"));
                }
                offsets.push(raw);
                previous = raw;
            }
            let mut component_graph = vec![Vec::new(); usize::from(glyph_count)];
            for (glyph_index, pair) in offsets.windows(2).enumerate() {
                if pair[0] != pair[1] {
                    component_graph[glyph_index] =
                        validate_glyph(&glyf[pair[0]..pair[1]], glyph_count)?;
                }
            }
            validate_composite_graph(&component_graph)?;
            Some(loca_format)
        } else {
            if self.table(*b"CFF ").is_none() && self.table(*b"CFF2").is_none() {
                return Err(FontError::MissingRequiredTable(*b"CFF "));
            }
            None
        };

        Ok(FontMetadata {
            units_per_em,
            glyph_count,
            horizontal_metric_count,
            cmap_encoding_count,
            loca_format,
        })
    }

    /// Extracts a validated TrueType simple-glyph outline. Composite glyph
    /// expansion is intentionally deferred until component transforms and
    /// point-attachment semantics are implemented.
    pub fn glyph_outline(&self, glyph_id: u16) -> Result<GlyphOutline, FontError> {
        let metadata = self.validate_core_tables()?;
        if self.flavor != SfntFlavor::TrueType || glyph_id >= metadata.glyph_count {
            return Err(FontError::InvalidGlyphData);
        }
        let head = self
            .table(*b"head")
            .ok_or(FontError::MissingRequiredTable(*b"head"))?;
        let loca_format = read_i16(head, 50)?;
        let loca = self
            .table(*b"loca")
            .ok_or(FontError::MissingRequiredTable(*b"loca"))?;
        let glyf = self
            .table(*b"glyf")
            .ok_or(FontError::MissingRequiredTable(*b"glyf"))?;
        let index = usize::from(glyph_id);
        let start = if loca_format == 0 {
            usize::from(read_u16(loca, index * 2)?)
                .checked_mul(2)
                .ok_or(FontError::OffsetOverflow)?
        } else {
            usize::try_from(read_u32(loca, index * 4)?).map_err(|_| FontError::OffsetOverflow)?
        };
        let end = if loca_format == 0 {
            usize::from(read_u16(loca, (index + 1) * 2)?)
                .checked_mul(2)
                .ok_or(FontError::OffsetOverflow)?
        } else {
            usize::try_from(read_u32(loca, (index + 1) * 4)?)
                .map_err(|_| FontError::OffsetOverflow)?
        };
        let glyph = glyf.get(start..end).ok_or(FontError::InvalidGlyphData)?;
        if glyph.is_empty() {
            return Ok(GlyphOutline::default());
        }
        parse_simple_glyph_outline(glyph)
    }

    pub fn byte_len(&self) -> usize {
        self.bytes.len()
    }
}

/// Validates bounded simple-glyph coordinate streams and composite component
/// records. It does not expand composites or execute hinting instructions.
fn validate_glyph(glyph: &[u8], glyph_count: u16) -> Result<Vec<u16>, FontError> {
    let mut components = Vec::new();
    if glyph.len() < 10 {
        return Err(FontError::InvalidGlyphData);
    }
    let contour_count = read_i16(glyph, 0)?;
    let x_min = read_i16(glyph, 2)?;
    let y_min = read_i16(glyph, 4)?;
    let x_max = read_i16(glyph, 6)?;
    let y_max = read_i16(glyph, 8)?;
    if x_min > x_max || y_min > y_max {
        return Err(FontError::InvalidGlyphData);
    }

    if contour_count >= 0 {
        let contours = usize::try_from(contour_count).map_err(|_| FontError::OffsetOverflow)?;
        let endpoints_end = 10usize
            .checked_add(contours.checked_mul(2).ok_or(FontError::OffsetOverflow)?)
            .ok_or(FontError::OffsetOverflow)?;
        if endpoints_end
            .checked_add(2)
            .filter(|end| *end <= glyph.len())
            .is_none()
        {
            return Err(FontError::InvalidGlyphData);
        }
        let mut previous = None;
        for index in 0..contours {
            let endpoint = read_u16(glyph, 10 + index * 2)?;
            if previous.is_some_and(|last| endpoint <= last) {
                return Err(FontError::InvalidGlyphData);
            }
            previous = Some(endpoint);
        }
        let point_count = previous.map_or(0usize, |last| usize::from(last) + 1);
        let instruction_length = usize::from(read_u16(glyph, endpoints_end)?);
        let instructions_start = endpoints_end + 2;
        let mut cursor = instructions_start
            .checked_add(instruction_length)
            .ok_or(FontError::OffsetOverflow)?;
        if cursor > glyph.len() {
            return Err(FontError::InvalidGlyphData);
        }

        let mut flags = Vec::with_capacity(point_count);
        while flags.len() < point_count {
            let flag = *glyph.get(cursor).ok_or(FontError::InvalidGlyphData)?;
            cursor += 1;
            if flag & 0xC0 != 0 {
                return Err(FontError::InvalidGlyphData);
            }
            flags.push(flag);
            if flag & 0x08 != 0 {
                let repeat = usize::from(*glyph.get(cursor).ok_or(FontError::InvalidGlyphData)?);
                cursor += 1;
                if flags
                    .len()
                    .checked_add(repeat)
                    .filter(|n| *n <= point_count)
                    .is_none()
                {
                    return Err(FontError::InvalidGlyphData);
                }
                flags.extend(std::iter::repeat_n(flag, repeat));
            }
        }

        let x_coordinates = decode_coordinate_axis(&flags, glyph, &mut cursor, 0x02, 0x10)?;
        let y_coordinates = decode_coordinate_axis(&flags, glyph, &mut cursor, 0x04, 0x20)?;
        if x_coordinates
            .iter()
            .any(|value| *value < i32::from(x_min) || *value > i32::from(x_max))
            || y_coordinates
                .iter()
                .any(|value| *value < i32::from(y_min) || *value > i32::from(y_max))
        {
            return Err(FontError::InvalidGlyphData);
        }
    } else {
        let mut cursor = 10usize;
        let mut component_count = 0usize;
        let mut has_instructions = false;
        loop {
            let flags = read_u16(glyph, cursor)?;
            let component_id = read_u16(glyph, cursor + 2)?;
            if component_id >= glyph_count || flags & 0xE000 != 0 {
                return Err(FontError::InvalidGlyphData);
            }
            cursor = cursor.checked_add(4).ok_or(FontError::OffsetOverflow)?;
            cursor = cursor
                .checked_add(if flags & 0x0001 != 0 { 4 } else { 2 })
                .ok_or(FontError::OffsetOverflow)?;
            let transform_modes = u32::from(flags & 0x0008 != 0)
                + u32::from(flags & 0x0040 != 0)
                + u32::from(flags & 0x0080 != 0);
            if transform_modes > 1 {
                return Err(FontError::InvalidGlyphData);
            }
            let transform_bytes = if flags & 0x0008 != 0 {
                2
            } else if flags & 0x0040 != 0 {
                4
            } else if flags & 0x0080 != 0 {
                8
            } else {
                0
            };
            cursor = cursor
                .checked_add(transform_bytes)
                .ok_or(FontError::OffsetOverflow)?;
            if cursor > glyph.len() {
                return Err(FontError::InvalidGlyphData);
            }
            component_count += 1;
            components.push(component_id);
            if component_count > usize::from(glyph_count) {
                return Err(FontError::InvalidGlyphData);
            }
            has_instructions |= flags & 0x0100 != 0;
            if flags & 0x0020 == 0 {
                break;
            }
        }
        if has_instructions {
            let instruction_length = usize::from(read_u16(glyph, cursor)?);
            cursor = cursor
                .checked_add(2)
                .and_then(|n| n.checked_add(instruction_length))
                .ok_or(FontError::OffsetOverflow)?;
            if cursor > glyph.len() {
                return Err(FontError::InvalidGlyphData);
            }
        }
    }
    Ok(components)
}

fn midpoint(a: i32, b: i32) -> Result<i32, FontError> {
    let sum = a.checked_add(b).ok_or(FontError::InvalidGlyphData)?;
    Ok(sum / 2)
}

fn parse_simple_glyph_outline(glyph: &[u8]) -> Result<GlyphOutline, FontError> {
    if glyph.len() < 10 {
        return Err(FontError::InvalidGlyphData);
    }
    let contour_count = read_i16(glyph, 0)?;
    if contour_count < 0 {
        return Err(FontError::CompositeOutlineUnsupported);
    }
    let contour_count = usize::try_from(contour_count).map_err(|_| FontError::InvalidGlyphData)?;
    let endpoints_end = 10usize
        .checked_add(
            contour_count
                .checked_mul(2)
                .ok_or(FontError::OffsetOverflow)?,
        )
        .ok_or(FontError::OffsetOverflow)?;
    let instruction_length = usize::from(read_u16(glyph, endpoints_end)?);
    let mut cursor = endpoints_end
        .checked_add(2)
        .and_then(|n| n.checked_add(instruction_length))
        .ok_or(FontError::OffsetOverflow)?;
    if cursor > glyph.len() {
        return Err(FontError::InvalidGlyphData);
    }

    let mut endpoints = Vec::with_capacity(contour_count);
    let mut previous = None;
    for index in 0..contour_count {
        let endpoint = read_u16(glyph, 10 + index * 2)?;
        if previous.is_some_and(|last| endpoint <= last) {
            return Err(FontError::InvalidGlyphData);
        }
        endpoints.push(usize::from(endpoint));
        previous = Some(endpoint);
    }
    let point_count = previous.map_or(0usize, |last| usize::from(last) + 1);
    let mut flags = Vec::with_capacity(point_count);
    while flags.len() < point_count {
        let flag = *glyph.get(cursor).ok_or(FontError::InvalidGlyphData)?;
        cursor += 1;
        if flag & 0xC0 != 0 {
            return Err(FontError::InvalidGlyphData);
        }
        flags.push(flag);
        if flag & 0x08 != 0 {
            let repeat = usize::from(*glyph.get(cursor).ok_or(FontError::InvalidGlyphData)?);
            cursor += 1;
            if flags
                .len()
                .checked_add(repeat)
                .filter(|count| *count <= point_count)
                .is_none()
            {
                return Err(FontError::InvalidGlyphData);
            }
            flags.extend(std::iter::repeat_n(flag, repeat));
        }
    }
    let xs = decode_coordinate_axis(&flags, glyph, &mut cursor, 0x02, 0x10)?;
    let ys = decode_coordinate_axis(&flags, glyph, &mut cursor, 0x04, 0x20)?;
    let mut points = Vec::with_capacity(point_count);
    for index in 0..point_count {
        points.push(GlyphPoint {
            x: xs[index],
            y: ys[index],
            on_curve: flags[index] & 0x01 != 0,
        });
    }

    let mut outline = GlyphOutline::default();
    let mut first = 0usize;
    for endpoint in endpoints {
        let contour = points
            .get(first..=endpoint)
            .ok_or(FontError::InvalidGlyphData)?
            .to_vec();
        append_contour_commands(&contour, &mut outline.commands)?;
        outline.contours.push(contour);
        first = endpoint + 1;
    }
    Ok(outline)
}

fn append_contour_commands(
    points: &[GlyphPoint],
    commands: &mut Vec<PathCommand>,
) -> Result<(), FontError> {
    if points.is_empty() {
        return Ok(());
    }
    let first = points[0];
    let last = *points.last().ok_or(FontError::InvalidGlyphData)?;
    let start = if first.on_curve {
        (first.x, first.y)
    } else if last.on_curve {
        (last.x, last.y)
    } else {
        (midpoint(first.x, last.x)?, midpoint(first.y, last.y)?)
    };
    commands.push(PathCommand::MoveTo {
        x: start.0,
        y: start.1,
    });

    let mut index = if first.on_curve { 1 } else { 0 };
    let mut consumed = 0usize;
    let mut current = start;
    while consumed < points.len() {
        let point = points[index % points.len()];
        if point.on_curve {
            commands.push(PathCommand::LineTo {
                x: point.x,
                y: point.y,
            });
            current = (point.x, point.y);
            index += 1;
            consumed += 1;
        } else {
            let next = points[(index + 1) % points.len()];
            let end = if next.on_curve {
                index += 2;
                consumed += 2;
                (next.x, next.y)
            } else {
                index += 1;
                consumed += 1;
                (midpoint(point.x, next.x)?, midpoint(point.y, next.y)?)
            };
            commands.push(PathCommand::QuadraticTo {
                control_x: point.x,
                control_y: point.y,
                x: end.0,
                y: end.1,
            });
            current = end;
        }
        if consumed > points.len() {
            return Err(FontError::InvalidGlyphData);
        }
    }
    if current != start {
        commands.push(PathCommand::LineTo {
            x: start.0,
            y: start.1,
        });
    }
    commands.push(PathCommand::Close);
    Ok(())
}

/// Decodes one TrueType coordinate axis from signed deltas into absolute
/// positions. The cursor advances only after each bounded read succeeds.
fn decode_coordinate_axis(
    flags: &[u8],
    glyph: &[u8],
    cursor: &mut usize,
    short_vector_bit: u8,
    same_or_positive_bit: u8,
) -> Result<Vec<i32>, FontError> {
    let mut coordinates = Vec::with_capacity(flags.len());
    let mut position = 0i32;
    for flag in flags {
        let delta = if flag & short_vector_bit != 0 {
            let magnitude = i32::from(*glyph.get(*cursor).ok_or(FontError::InvalidGlyphData)?);
            *cursor = cursor.checked_add(1).ok_or(FontError::OffsetOverflow)?;
            if flag & same_or_positive_bit != 0 {
                magnitude
            } else {
                -magnitude
            }
        } else if flag & same_or_positive_bit != 0 {
            0
        } else {
            let end = cursor.checked_add(2).ok_or(FontError::OffsetOverflow)?;
            let pair = glyph.get(*cursor..end).ok_or(FontError::InvalidGlyphData)?;
            *cursor = end;
            i32::from(i16::from_be_bytes([pair[0], pair[1]]))
        };
        position = position
            .checked_add(delta)
            .ok_or(FontError::InvalidGlyphData)?;
        if i16::try_from(position).is_err() {
            return Err(FontError::InvalidGlyphData);
        }
        coordinates.push(position);
    }
    Ok(coordinates)
}

/// Iterative graph walk: rejects cycles and limits nested composite depth.
/// The stack is bounded by MAX_COMPOSITE_DEPTH, avoiding attacker-controlled
/// recursive call stacks.
const MAX_COMPOSITE_DEPTH: usize = 64;

fn validate_composite_graph(graph: &[Vec<u16>]) -> Result<(), FontError> {
    let mut state = vec![0u8; graph.len()];
    for root in 0..graph.len() {
        if state[root] != 0 {
            continue;
        }
        let mut stack = vec![(root, 0usize)];
        state[root] = 1;
        while let Some((node, next_edge)) = stack.last_mut() {
            if *next_edge >= graph[*node].len() {
                state[*node] = 2;
                stack.pop();
                continue;
            }
            let child = usize::from(graph[*node][*next_edge]);
            *next_edge += 1;
            if child >= graph.len() {
                return Err(FontError::InvalidGlyphData);
            }
            match state[child] {
                1 => return Err(FontError::CompositeCycle),
                2 => continue,
                _ => {
                    if stack.len() >= MAX_COMPOSITE_DEPTH {
                        return Err(FontError::CompositeDepthExceeded);
                    }
                    state[child] = 1;
                    stack.push((child, 0));
                }
            }
        }
    }
    Ok(())
}

fn validate_cmap_subtable(cmap: &[u8], offset: usize, glyph_count: u16) -> Result<(), FontError> {
    let format = read_u16(cmap, offset)?;
    let (length, minimum) = match format {
        0 => (usize::from(read_u16(cmap, offset + 2)?), 262usize),
        2 => (usize::from(read_u16(cmap, offset + 2)?), 518usize),
        4 => (usize::from(read_u16(cmap, offset + 2)?), 16usize),
        6 => (usize::from(read_u16(cmap, offset + 2)?), 10usize),
        8 => (
            usize::try_from(read_u32(cmap, offset + 4)?).map_err(|_| FontError::OffsetOverflow)?,
            8208usize,
        ),
        10 => (
            usize::try_from(read_u32(cmap, offset + 4)?).map_err(|_| FontError::OffsetOverflow)?,
            20usize,
        ),
        12 | 13 => (
            usize::try_from(read_u32(cmap, offset + 4)?).map_err(|_| FontError::OffsetOverflow)?,
            16usize,
        ),
        14 => (
            usize::try_from(read_u32(cmap, offset + 2)?).map_err(|_| FontError::OffsetOverflow)?,
            10usize,
        ),
        other => return Err(FontError::UnsupportedCmapFormat(other)),
    };
    let end = offset
        .checked_add(length)
        .ok_or(FontError::OffsetOverflow)?;
    if length < minimum || end > cmap.len() {
        return Err(FontError::InvalidCoreTable(*b"cmap"));
    }

    // Validate variable-length arrays and the mapping values they contain.
    match format {
        0 => {
            for index in 0..256usize {
                if u16::from(cmap[offset + 6 + index]) >= glyph_count {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
            }
        }
        12 | 13 => {
            if read_u16(cmap, offset + 2)? != 0 {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            let groups = usize::try_from(read_u32(cmap, offset + 12)?)
                .map_err(|_| FontError::OffsetOverflow)?;
            let expected = 16usize
                .checked_add(groups.checked_mul(12).ok_or(FontError::OffsetOverflow)?)
                .ok_or(FontError::OffsetOverflow)?;
            if expected != length {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            let mut previous_end = None;
            for index in 0..groups {
                let record = offset + 16 + index * 12;
                let start = read_u32(cmap, record)?;
                let end = read_u32(cmap, record + 4)?;
                let glyph = read_u32(cmap, record + 8)?;
                if start > end
                    || end > 0x10_FFFF
                    || previous_end.is_some_and(|previous| start <= previous)
                    || (format == 12
                        && glyph
                            .checked_add(end - start)
                            .is_none_or(|last| last >= u32::from(glyph_count)))
                    || (format == 13 && glyph >= u32::from(glyph_count))
                {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
                previous_end = Some(end);
            }
        }
        8 => validate_cmap_format_8(cmap, offset, length, glyph_count)?,
        14 => validate_cmap_format_14(cmap, offset, length, glyph_count)?,
        2 => {
            let mut max_key = 0usize;
            for index in 0..256usize {
                let key = usize::from(read_u16(cmap, offset + 6 + index * 2)?);
                if key % 8 != 0 {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
                max_key = max_key.max(key);
            }
            let subheader_count = max_key / 8 + 1;
            let subheaders_start = offset.checked_add(518).ok_or(FontError::OffsetOverflow)?;
            let subheaders_bytes = subheader_count
                .checked_mul(8)
                .ok_or(FontError::OffsetOverflow)?;
            let glyph_array_start = subheaders_start
                .checked_add(subheaders_bytes)
                .ok_or(FontError::OffsetOverflow)?;
            let subtable_end = offset
                .checked_add(length)
                .ok_or(FontError::OffsetOverflow)?;
            if glyph_array_start > subtable_end {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }

            let mut used_subheaders = vec![false; subheader_count];
            used_subheaders[0] = true;
            for index in 0..256usize {
                let key = usize::from(read_u16(cmap, offset + 6 + index * 2)?);
                let subheader_index = key / 8;
                if subheader_index >= subheader_count {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
                used_subheaders[subheader_index] = true;
            }

            let mut mapping_work = 0usize;
            for (index, is_used) in used_subheaders.iter().copied().enumerate() {
                let subheader = subheaders_start
                    .checked_add(index.checked_mul(8).ok_or(FontError::OffsetOverflow)?)
                    .ok_or(FontError::OffsetOverflow)?;
                let first_code = usize::from(read_u16(cmap, subheader)?);
                let entry_count = usize::from(read_u16(cmap, subheader + 2)?);
                if first_code
                    .checked_add(entry_count)
                    .is_none_or(|end| end > 256)
                {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }

                if entry_count == 0 {
                    continue;
                }
                let range_word = subheader + 6;
                let range_offset = usize::from(read_u16(cmap, range_word)?);
                let first_glyph = range_word
                    .checked_add(range_offset)
                    .ok_or(FontError::OffsetOverflow)?;
                let glyph_bytes = entry_count
                    .checked_mul(2)
                    .ok_or(FontError::OffsetOverflow)?;
                let glyph_end = first_glyph
                    .checked_add(glyph_bytes)
                    .ok_or(FontError::OffsetOverflow)?;
                if range_offset == 0
                    || range_offset % 2 != 0
                    || first_glyph < glyph_array_start
                    || glyph_end > subtable_end
                {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }

                if !is_used {
                    continue;
                }
                mapping_work = mapping_work
                    .checked_add(entry_count)
                    .ok_or(FontError::OffsetOverflow)?;
                if mapping_work > 0x1_0100 {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
                let delta = read_i16(cmap, subheader + 4)? as u16;
                for entry in 0..entry_count {
                    let glyph_offset = first_glyph
                        .checked_add(entry.checked_mul(2).ok_or(FontError::OffsetOverflow)?)
                        .ok_or(FontError::OffsetOverflow)?;
                    let raw_glyph = read_u16(cmap, glyph_offset)?;
                    let glyph = if raw_glyph == 0 {
                        0
                    } else {
                        raw_glyph.wrapping_add(delta)
                    };
                    if glyph >= glyph_count {
                        return Err(FontError::InvalidCoreTable(*b"cmap"));
                    }
                }
            }
        }
        4 => {
            let segment_count_x2 = usize::from(read_u16(cmap, offset + 6)?);
            if segment_count_x2 == 0 || segment_count_x2 % 2 != 0 {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            let segments = segment_count_x2 / 2;
            let arrays_end = 16usize
                .checked_add(segments.checked_mul(8).ok_or(FontError::OffsetOverflow)?)
                .ok_or(FontError::OffsetOverflow)?;
            if arrays_end > length {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }

            let end_codes = offset + 14;
            let reserved_pad = end_codes + segments * 2;
            let start_codes = reserved_pad + 2;
            let range_offsets = start_codes + segments * 4;
            if read_u16(cmap, reserved_pad)? != 0
                || read_u16(cmap, end_codes + (segments - 1) * 2)? != u16::MAX
            {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            let glyph_array_start = offset + arrays_end;
            let subtable_end = offset + length;
            let mut previous_end = None;
            let mut mapping_work = 0usize;
            for index in 0..segments {
                let start_code = read_u16(cmap, start_codes + index * 2)?;
                let end_code = read_u16(cmap, end_codes + index * 2)?;
                if start_code > end_code
                    || previous_end.is_some_and(|previous| start_code <= previous)
                    || previous_end.is_some_and(|previous| end_code <= previous)
                {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
                previous_end = Some(end_code);
                mapping_work = mapping_work
                    .checked_add(usize::from(end_code - start_code) + 1)
                    .ok_or(FontError::OffsetOverflow)?;
                if mapping_work > 0x1_0000 {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }

                let range_word = range_offsets + index * 2;
                let range_offset = usize::from(read_u16(cmap, range_word)?);
                let glyph_array_base = if range_offset == 0 {
                    None
                } else {
                    let first_glyph = range_word
                        .checked_add(range_offset)
                        .ok_or(FontError::OffsetOverflow)?;
                    let entries = usize::from(end_code - start_code) + 1;
                    let last_glyph_end = first_glyph
                        .checked_add(entries.checked_mul(2).ok_or(FontError::OffsetOverflow)?)
                        .ok_or(FontError::OffsetOverflow)?;
                    if first_glyph < glyph_array_start
                        || last_glyph_end > subtable_end
                        || range_offset % 2 != 0
                    {
                        return Err(FontError::InvalidCoreTable(*b"cmap"));
                    }
                    Some(first_glyph)
                };

                // Resolve every codepoint mapping, including idDelta and the
                // glyph-array indirection. A zero glyph remains the .notdef
                // mapping and is valid; all nonzero results must exist.
                let delta = read_u16(cmap, start_codes + segments * 2 + index * 2)?;
                for codepoint in start_code..=end_code {
                    let glyph = if let Some(base) = glyph_array_base {
                        let entry_index = usize::from(codepoint - start_code);
                        let glyph_offset = base
                            .checked_add(
                                entry_index
                                    .checked_mul(2)
                                    .ok_or(FontError::OffsetOverflow)?,
                            )
                            .ok_or(FontError::OffsetOverflow)?;
                        let glyph_index = read_u16(cmap, glyph_offset)?;
                        if glyph_index == 0 {
                            0
                        } else {
                            glyph_index.wrapping_add(delta)
                        }
                    } else {
                        codepoint.wrapping_add(delta)
                    };
                    if glyph != 0 && glyph >= glyph_count {
                        return Err(FontError::InvalidCoreTable(*b"cmap"));
                    }
                }
            }
        }
        10 => {
            if read_u16(cmap, offset + 2)? != 0 {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            let start_char = read_u32(cmap, offset + 12)?;
            let num_chars = usize::try_from(read_u32(cmap, offset + 16)?)
                .map_err(|_| FontError::OffsetOverflow)?;
            let expected = 20usize
                .checked_add(num_chars.checked_mul(2).ok_or(FontError::OffsetOverflow)?)
                .ok_or(FontError::OffsetOverflow)?;
            if expected != length
                || start_char
                    .checked_add(u32::try_from(num_chars).map_err(|_| FontError::OffsetOverflow)?)
                    .is_none_or(|end| end > 0x11_0000)
            {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            for index in 0..num_chars {
                if read_u16(cmap, offset + 20 + index * 2)? >= glyph_count {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
            }
        }
        6 => {
            let first_code = usize::from(read_u16(cmap, offset + 6)?);
            let entries = usize::from(read_u16(cmap, offset + 8)?);
            let expected = 10usize
                .checked_add(entries.checked_mul(2).ok_or(FontError::OffsetOverflow)?)
                .ok_or(FontError::OffsetOverflow)?;
            if expected != length
                || first_code
                    .checked_add(entries)
                    .is_none_or(|end| end > 0x1_0000)
            {
                return Err(FontError::InvalidCoreTable(*b"cmap"));
            }
            for index in 0..entries {
                if read_u16(cmap, offset + 10 + index * 2)? >= glyph_count {
                    return Err(FontError::InvalidCoreTable(*b"cmap"));
                }
            }
        }
        _ => {}
    }
    Ok(())
}

fn validate_cmap_format_8(
    cmap: &[u8],
    offset: usize,
    length: usize,
    glyph_count: u16,
) -> Result<(), FontError> {
    let invalid = || FontError::InvalidCoreTable(*b"cmap");
    if read_u16(cmap, offset + 2)? != 0 {
        return Err(invalid());
    }
    // Fixed header: 12 bytes, 8 KiB bitmap, then the group count.
    let groups_count =
        usize::try_from(read_u32(cmap, offset + 8204)?).map_err(|_| FontError::OffsetOverflow)?;
    let expected = 8208usize
        .checked_add(
            groups_count
                .checked_mul(12)
                .ok_or(FontError::OffsetOverflow)?,
        )
        .ok_or(FontError::OffsetOverflow)?;
    if expected != length {
        return Err(invalid());
    }

    let groups_start = offset.checked_add(8208).ok_or(FontError::OffsetOverflow)?;
    let mut previous_end = None;
    for index in 0..groups_count {
        let record = groups_start
            .checked_add(index.checked_mul(12).ok_or(FontError::OffsetOverflow)?)
            .ok_or(FontError::OffsetOverflow)?;
        let start = read_u32(cmap, record)?;
        let end = read_u32(cmap, record + 4)?;
        let start_glyph = read_u32(cmap, record + 8)?;
        if start > end
            || previous_end.is_some_and(|previous| start <= previous)
            || start_glyph
                .checked_add(end - start)
                .is_none_or(|last_glyph| last_glyph >= u32::from(glyph_count))
        {
            return Err(invalid());
        }
        previous_end = Some(end);

        // Keep mixed-width codes as packed integers; do not treat them as
        // Unicode scalar values. Cross-check the is32 lead-word bitmap.
        if end <= 0xFFFF {
            for word in start..=end {
                let byte = cmap[offset + 12 + (word / 8) as usize];
                let mask = 1u8 << (7 - (word % 8));
                if byte & mask != 0 {
                    return Err(invalid());
                }
            }
        } else if start > 0xFFFF {
            for word in (start >> 16)..=(end >> 16) {
                let byte = cmap[offset + 12 + (word / 8) as usize];
                let mask = 1u8 << (7 - (word % 8));
                if byte & mask == 0 {
                    return Err(invalid());
                }
            }
        } else {
            return Err(invalid());
        }
    }
    Ok(())
}

fn read_u24(bytes: &[u8], offset: usize) -> Result<u32, FontError> {
    let s = bytes
        .get(offset..offset.checked_add(3).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::TruncatedDirectory)?;
    Ok((u32::from(s[0]) << 16) | (u32::from(s[1]) << 8) | u32::from(s[2]))
}
fn is_unicode_scalar(v: u32) -> bool {
    v <= 0x10_FFFF && !(0xD800..=0xDFFF).contains(&v)
}
fn is_variation_selector(v: u32) -> bool {
    (0xFE00..=0xFE0F).contains(&v) || (0xE0100..=0xE01EF).contains(&v)
}
fn validate_cmap_format_14(
    cmap: &[u8],
    offset: usize,
    length: usize,
    glyph_count: u16,
) -> Result<(), FontError> {
    let invalid = || FontError::InvalidCoreTable(*b"cmap");
    let count =
        usize::try_from(read_u32(cmap, offset + 6)?).map_err(|_| FontError::OffsetOverflow)?;
    let records_end = 10usize
        .checked_add(count.checked_mul(11).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::OffsetOverflow)?;
    let subtable_end = offset
        .checked_add(length)
        .ok_or(FontError::OffsetOverflow)?;
    if records_end > length {
        return Err(invalid());
    }
    let mut previous_selector = None;
    for i in 0..count {
        let rec = offset + 10 + i * 11;
        let selector = read_u24(cmap, rec)?;
        if !is_variation_selector(selector) || previous_selector.is_some_and(|p| selector <= p) {
            return Err(invalid());
        }
        previous_selector = Some(selector);
        let default_rel =
            usize::try_from(read_u32(cmap, rec + 3)?).map_err(|_| FontError::OffsetOverflow)?;
        let nondefault_rel =
            usize::try_from(read_u32(cmap, rec + 7)?).map_err(|_| FontError::OffsetOverflow)?;
        if default_rel != 0 {
            let start = offset
                .checked_add(default_rel)
                .ok_or(FontError::OffsetOverflow)?;
            if start < offset + records_end
                || start.checked_add(4).is_none_or(|end| end > subtable_end)
            {
                return Err(invalid());
            }
            let n =
                usize::try_from(read_u32(cmap, start)?).map_err(|_| FontError::OffsetOverflow)?;
            let end = start
                .checked_add(
                    4usize
                        .checked_add(n.checked_mul(4).ok_or(FontError::OffsetOverflow)?)
                        .ok_or(FontError::OffsetOverflow)?,
                )
                .ok_or(FontError::OffsetOverflow)?;
            if start < offset + records_end || end > subtable_end {
                return Err(invalid());
            }
            let mut previous_end = None;
            for j in 0..n {
                let entry = start + 4 + j * 4;
                let first = read_u24(cmap, entry)?;
                let last = first
                    .checked_add(u32::from(cmap[entry + 3]))
                    .ok_or(FontError::OffsetOverflow)?;
                if !is_unicode_scalar(first)
                    || !is_unicode_scalar(last)
                    || (first <= 0xDFFF && last >= 0xD800)
                    || previous_end.is_some_and(|p| first <= p)
                {
                    return Err(invalid());
                }
                previous_end = Some(last);
            }
        }
        if nondefault_rel != 0 {
            let start = offset
                .checked_add(nondefault_rel)
                .ok_or(FontError::OffsetOverflow)?;
            if start < offset + records_end
                || start.checked_add(4).is_none_or(|end| end > subtable_end)
            {
                return Err(invalid());
            }
            let n =
                usize::try_from(read_u32(cmap, start)?).map_err(|_| FontError::OffsetOverflow)?;
            let end = start
                .checked_add(
                    4usize
                        .checked_add(n.checked_mul(5).ok_or(FontError::OffsetOverflow)?)
                        .ok_or(FontError::OffsetOverflow)?,
                )
                .ok_or(FontError::OffsetOverflow)?;
            if start < offset + records_end || end > subtable_end {
                return Err(invalid());
            }
            let mut previous_codepoint = None;
            for j in 0..n {
                let entry = start + 4 + j * 5;
                let cp = read_u24(cmap, entry)?;
                let glyph = read_u16(cmap, entry + 3)?;
                if !is_unicode_scalar(cp)
                    || previous_codepoint.is_some_and(|p| cp <= p)
                    || glyph >= glyph_count
                {
                    return Err(invalid());
                }
                previous_codepoint = Some(cp);
            }
        }
    }
    Ok(())
}

fn read_i16(bytes: &[u8], offset: usize) -> Result<i16, FontError> {
    let slice = bytes
        .get(offset..offset.checked_add(2).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::TruncatedDirectory)?;
    Ok(i16::from_be_bytes([slice[0], slice[1]]))
}

fn read_u16(bytes: &[u8], offset: usize) -> Result<u16, FontError> {
    let slice = bytes
        .get(offset..offset.checked_add(2).ok_or(FontError::OffsetOverflow)?)
        .ok_or(FontError::TruncatedDirectory)?;
    Ok(u16::from_be_bytes([slice[0], slice[1]]))
}

fn read_u32(bytes: &[u8], offset: usize) -> Result<u32, FontError> {
    let slice = bytes
        .get(offset..offset.checked_add(4).ok_or(FontError::OffsetOverflow)?)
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
    OverlappingTables { first: [u8; 4], second: [u8; 4] },
    MissingRequiredTable([u8; 4]),
    InvalidCoreTable([u8; 4]),
    UnsupportedCmapFormat(u16),
    InvalidGlyphData,
    CompositeCycle,
    CompositeDepthExceeded,
    CompositeOutlineUnsupported,
}

impl fmt::Display for FontError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::FontTooLarge { actual, limit } => {
                write!(f, "font is {actual} bytes; limit is {limit}")
            }
            Self::TruncatedHeader => write!(f, "font header is truncated"),
            Self::InvalidSignature => write!(f, "unsupported or invalid SFNT signature"),
            Self::UnsupportedContainer => write!(f, "font container is not supported yet"),
            Self::EmptyDirectory => write!(f, "font has no table records"),
            Self::TooManyTables { actual, limit } => {
                write!(f, "font has {actual} tables; limit is {limit}")
            }
            Self::TruncatedDirectory => write!(f, "font table directory is truncated"),
            Self::OffsetOverflow => write!(f, "font table offset arithmetic overflowed"),
            Self::DuplicateTableTag(tag) => write!(f, "duplicate font table tag: {:?}", tag),
            Self::TableOutOfBounds { tag } => {
                write!(f, "font table is outside the input: {:?}", tag)
            }
            Self::OverlappingTables { first, second } => {
                write!(f, "font tables {:?} and {:?} overlap", first, second)
            }
            Self::MissingRequiredTable(tag) => {
                write!(f, "required font table is missing: {:?}", tag)
            }
            Self::InvalidCoreTable(tag) => write!(f, "font core table is malformed: {:?}", tag),
            Self::UnsupportedCmapFormat(format) => {
                write!(f, "cmap format {format} is not supported by the validator")
            }
            Self::InvalidGlyphData => write!(f, "TrueType glyph data is malformed"),
            Self::CompositeCycle => write!(f, "composite glyph references contain a cycle"),
            Self::CompositeDepthExceeded => {
                write!(f, "composite glyph nesting exceeds the configured limit")
            }
            Self::CompositeOutlineUnsupported => {
                write!(f, "composite glyph outline expansion is not supported yet")
            }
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

    fn font_with_core_tables() -> Vec<u8> {
        let tables: [(&[u8; 4], Vec<u8>); 7] = [
            (b"head", {
                let mut v = vec![0u8; 54];
                v[12..16].copy_from_slice(&0x5F0F3CF5u32.to_be_bytes());
                v[18..20].copy_from_slice(&1000u16.to_be_bytes());
                v[50..52].copy_from_slice(&0i16.to_be_bytes());
                v
            }),
            (b"maxp", {
                let mut v = vec![0u8; 6];
                v[4..6].copy_from_slice(&2u16.to_be_bytes());
                v
            }),
            (b"hhea", {
                let mut v = vec![0u8; 36];
                v[34..36].copy_from_slice(&1u16.to_be_bytes());
                v
            }),
            (b"hmtx", vec![0u8; 6]),
            (b"cmap", {
                let mut v = vec![0u8; 36];
                v[2..4].copy_from_slice(&1u16.to_be_bytes());
                v[4..6].copy_from_slice(&3u16.to_be_bytes());
                v[6..8].copy_from_slice(&1u16.to_be_bytes());
                v[8..12].copy_from_slice(&12u32.to_be_bytes());
                v[12..14].copy_from_slice(&4u16.to_be_bytes());
                v[14..16].copy_from_slice(&24u16.to_be_bytes());
                v[18..20].copy_from_slice(&2u16.to_be_bytes());
                v[26..28].copy_from_slice(&u16::MAX.to_be_bytes());
                v[30..32].copy_from_slice(&u16::MAX.to_be_bytes());
                v[32..34].copy_from_slice(&1u16.to_be_bytes());
                v
            }),
            (b"loca", vec![0u8; 6]),
            (b"glyf", vec![0u8; 1]),
        ];
        let directory_end = 12 + tables.len() * 16;
        let total: usize = tables.iter().map(|(_, data)| data.len()).sum();
        let mut bytes = vec![0u8; directory_end + total];
        bytes[0..4].copy_from_slice(&[0, 1, 0, 0]);
        bytes[4..6].copy_from_slice(&(tables.len() as u16).to_be_bytes());
        let mut offset = directory_end;
        for (i, (tag, data)) in tables.iter().enumerate() {
            let record = 12 + i * 16;
            bytes[record..record + 4].copy_from_slice(*tag);
            bytes[record + 8..record + 12].copy_from_slice(&(offset as u32).to_be_bytes());
            bytes[record + 12..record + 16].copy_from_slice(&(data.len() as u32).to_be_bytes());
            bytes[offset..offset + data.len()].copy_from_slice(data);
            offset += data.len();
        }
        bytes
    }

    #[test]
    fn validates_core_metrics_and_cmap_directory() {
        let font = FontData::from_bytes(font_with_core_tables()).unwrap();
        let metadata = font.validate_core_tables().unwrap();
        assert_eq!(metadata.units_per_em, 1000);
        assert_eq!(metadata.glyph_count, 2);
        assert_eq!(metadata.horizontal_metric_count, 1);
        assert_eq!(metadata.cmap_encoding_count, 1);
        assert_eq!(metadata.loca_format, Some(0));
    }

    #[test]
    fn validates_cmap_format_4_segment_order_and_glyph_array_offsets() {
        // One segment plus the required 0xFFFF sentinel segment.
        let mut cmap = vec![0u8; 36];
        cmap[0..2].copy_from_slice(&4u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&36u16.to_be_bytes());
        cmap[6..8].copy_from_slice(&4u16.to_be_bytes());
        // endCode[0..2]
        cmap[14..16].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[16..18].copy_from_slice(&0xFFFFu16.to_be_bytes());
        // reservedPad remains zero
        // startCode[0..2]
        cmap[20..22].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[22..24].copy_from_slice(&0xFFFFu16.to_be_bytes());
        // idDelta maps U+0041 to .notdef and the terminal sentinel to glyph 0.
        cmap[24..26].copy_from_slice(&0xFFBFu16.to_be_bytes());
        cmap[26..28].copy_from_slice(&1u16.to_be_bytes());
        // idRangeOffset[0..2] = 0 (direct delta mapping)
        assert_eq!(validate_cmap_subtable(&cmap, 0, 10), Ok(()));

        // Segments may not overlap or appear out of order.
        cmap[22..24].copy_from_slice(&0x0041u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 10),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        // Restore and make the nonzero glyph-array offset point outside the subtable.
        cmap[22..24].copy_from_slice(&0xFFFFu16.to_be_bytes());
        cmap[28..30].copy_from_slice(&u16::MAX.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 10),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_4_resolved_glyph_ids() {
        // One mapped codepoint plus the mandatory terminal segment.
        let mut cmap = vec![0u8; 36];
        cmap[0..2].copy_from_slice(&4u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&36u16.to_be_bytes());
        cmap[6..8].copy_from_slice(&4u16.to_be_bytes());
        cmap[14..16].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[16..18].copy_from_slice(&0xFFFFu16.to_be_bytes());
        cmap[20..22].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[22..24].copy_from_slice(&0xFFFFu16.to_be_bytes());
        // Delta maps U+0041 to glyph 1 and U+FFFF to glyph 0.
        cmap[24..26].copy_from_slice(&0xFFC0u16.to_be_bytes());
        cmap[26..28].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));

        // A direct-delta mapping to a nonexistent glyph is invalid.
        cmap[24..26].copy_from_slice(&0xFFC1u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_4_indirect_glyph_ids_after_delta() {
        // The first segment's idRangeOffset points at a one-entry glyph array.
        let mut cmap = vec![0u8; 38];
        cmap[0..2].copy_from_slice(&4u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&38u16.to_be_bytes());
        cmap[6..8].copy_from_slice(&4u16.to_be_bytes());
        cmap[14..16].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[16..18].copy_from_slice(&0xFFFFu16.to_be_bytes());
        cmap[20..22].copy_from_slice(&0x0041u16.to_be_bytes());
        cmap[22..24].copy_from_slice(&0xFFFFu16.to_be_bytes());
        cmap[24..26].copy_from_slice(&0u16.to_be_bytes());
        cmap[26..28].copy_from_slice(&1u16.to_be_bytes());
        cmap[28..30].copy_from_slice(&4u16.to_be_bytes());
        cmap[30..32].copy_from_slice(&0u16.to_be_bytes());
        cmap[32..34].copy_from_slice(&1u16.to_be_bytes());
        cmap[34..36].copy_from_slice(&0u16.to_be_bytes());
        cmap[36..38].copy_from_slice(&0u16.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));
        // Change the actual glyph-array entry to an invalid glyph ID.
        cmap[32..34].copy_from_slice(&2u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    fn format_2_fixture(glyph: u16, delta: i16) -> Vec<u8> {
        let mut cmap = vec![0u8; 528];
        cmap[0..2].copy_from_slice(&2u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&528u16.to_be_bytes());
        // SubHeader 0 maps the single-byte value 65 through one glyph entry.
        cmap[518..520].copy_from_slice(&65u16.to_be_bytes());
        cmap[520..522].copy_from_slice(&1u16.to_be_bytes());
        cmap[522..524].copy_from_slice(&delta.to_be_bytes());
        cmap[524..526].copy_from_slice(&2u16.to_be_bytes());
        cmap[526..528].copy_from_slice(&glyph.to_be_bytes());
        cmap
    }

    #[test]
    fn validates_format_2_subheader_mapping_and_delta() {
        // A nonzero glyph-array entry receives idDelta modulo 65536.
        let cmap = format_2_fixture(1, 1);
        assert_eq!(validate_cmap_subtable(&cmap, 0, 3), Ok(()));

        // A zero glyph-array entry remains .notdef even with a nonzero delta.
        let cmap = format_2_fixture(0, 1);
        assert_eq!(validate_cmap_subtable(&cmap, 0, 3), Ok(()));

        // The resolved glyph ID must be within maxp.numGlyphs.
        let cmap = format_2_fixture(2, 1);
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_malformed_format_2_keys_subheaders_and_glyph_offsets() {
        let mut cmap = format_2_fixture(1, 0);
        cmap[6..8].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        let mut cmap = format_2_fixture(1, 0);
        // A key to subHeader 1 requires a second complete subHeader record.
        cmap[6 + 0x81 * 2..8 + 0x81 * 2].copy_from_slice(&8u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        let mut cmap = format_2_fixture(1, 0);
        cmap[524..526].copy_from_slice(&0u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        let mut cmap = format_2_fixture(1, 0);
        cmap[518..520].copy_from_slice(&255u16.to_be_bytes());
        cmap[520..522].copy_from_slice(&2u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn format_4_applies_delta_to_codepoint_zero() {
        let mut cmap = vec![0u8; 36];
        cmap[0..2].copy_from_slice(&4u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&36u16.to_be_bytes());
        cmap[6..8].copy_from_slice(&4u16.to_be_bytes());
        cmap[14..16].copy_from_slice(&0u16.to_be_bytes());
        cmap[16..18].copy_from_slice(&u16::MAX.to_be_bytes());
        cmap[20..22].copy_from_slice(&0u16.to_be_bytes());
        cmap[22..24].copy_from_slice(&u16::MAX.to_be_bytes());
        cmap[24..26].copy_from_slice(&1u16.to_be_bytes());
        cmap[26..28].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));
    }

    #[test]
    fn validates_format_8_mixed_width_groups_and_bitmap() {
        let mut cmap = vec![0u8; 8220];
        cmap[0..2].copy_from_slice(&8u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&8220u32.to_be_bytes());
        cmap[8204..8208].copy_from_slice(&1u32.to_be_bytes());
        cmap[8208..8212].copy_from_slice(&0x41u32.to_be_bytes());
        cmap[8212..8216].copy_from_slice(&0x42u32.to_be_bytes());
        cmap[8216..8220].copy_from_slice(&1u32.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 3), Ok(()));

        cmap[12 + (0x41 / 8)] |= 1 << (7 - (0x41 % 8));
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_8_32_bit_group_lead_words() {
        let mut cmap = vec![0u8; 8220];
        cmap[0..2].copy_from_slice(&8u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&8220u32.to_be_bytes());
        cmap[8204..8208].copy_from_slice(&1u32.to_be_bytes());
        cmap[8208..8212].copy_from_slice(&0xD800_DC00u32.to_be_bytes());
        cmap[8212..8216].copy_from_slice(&0xD800_DC01u32.to_be_bytes());
        cmap[8216..8220].copy_from_slice(&1u32.to_be_bytes());
        let lead_word = 0xD800usize;
        cmap[12 + lead_word / 8] |= 1 << (7 - (lead_word % 8));
        assert_eq!(validate_cmap_subtable(&cmap, 0, 3), Ok(()));

        cmap[12 + lead_word / 8] = 0;
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_malformed_format_8_headers_groups_and_glyph_ranges() {
        let mut cmap = vec![0u8; 8220];
        cmap[0..2].copy_from_slice(&8u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&8220u32.to_be_bytes());
        cmap[8204..8208].copy_from_slice(&1u32.to_be_bytes());
        cmap[8208..8212].copy_from_slice(&0x41u32.to_be_bytes());
        cmap[8212..8216].copy_from_slice(&0x42u32.to_be_bytes());
        cmap[8216..8220].copy_from_slice(&1u32.to_be_bytes());

        cmap[2..4].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
        cmap[2..4].fill(0);

        cmap[8212..8216].copy_from_slice(&0x40u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
        cmap[8212..8216].copy_from_slice(&0x42u32.to_be_bytes());

        cmap[8216..8220].copy_from_slice(&2u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        cmap[8216..8220].copy_from_slice(&1u32.to_be_bytes());
        cmap[4..8].copy_from_slice(&8219u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 3),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_10_reserved_range_and_glyph_ids() {
        let mut cmap = vec![0u8; 24];
        cmap[0..2].copy_from_slice(&10u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&24u32.to_be_bytes());
        cmap[12..16].copy_from_slice(&0x10_FFFEu32.to_be_bytes());
        cmap[16..20].copy_from_slice(&2u32.to_be_bytes());
        cmap[20..22].copy_from_slice(&1u16.to_be_bytes());
        cmap[22..24].copy_from_slice(&0u16.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));

        cmap[20..22].copy_from_slice(&2u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        cmap[20..22].copy_from_slice(&1u16.to_be_bytes());
        cmap[2..4].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_format_10_ranges_past_unicode_limit_and_trailing_data() {
        let mut cmap = vec![0u8; 22];
        cmap[0..2].copy_from_slice(&10u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&22u32.to_be_bytes());
        cmap[12..16].copy_from_slice(&0x11_0000u32.to_be_bytes());
        cmap[16..20].copy_from_slice(&1u32.to_be_bytes());
        cmap[20..22].copy_from_slice(&1u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
        cmap[12..16].copy_from_slice(&0u32.to_be_bytes());
        cmap.extend_from_slice(&0u16.to_be_bytes());
        cmap[4..8].copy_from_slice(&24u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_cmap_format_12_and_13_group_semantics() {
        let mut format12 = vec![0u8; 28];
        format12[0..2].copy_from_slice(&12u16.to_be_bytes());
        format12[4..8].copy_from_slice(&28u32.to_be_bytes());
        format12[12..16].copy_from_slice(&1u32.to_be_bytes());
        format12[16..20].copy_from_slice(&65u32.to_be_bytes());
        format12[20..24].copy_from_slice(&67u32.to_be_bytes());
        format12[24..28].copy_from_slice(&1u32.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&format12, 0, 5), Ok(()));

        // The final glyph ID would exceed maxp.numGlyphs.
        format12[24..28].copy_from_slice(&3u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&format12, 0, 5),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        let mut format13 = vec![0u8; 40];
        format13[0..2].copy_from_slice(&13u16.to_be_bytes());
        format13[4..8].copy_from_slice(&40u32.to_be_bytes());
        format13[12..16].copy_from_slice(&2u32.to_be_bytes());
        format13[16..20].copy_from_slice(&0x100u32.to_be_bytes());
        format13[20..24].copy_from_slice(&0x101u32.to_be_bytes());
        format13[24..28].copy_from_slice(&2u32.to_be_bytes());
        format13[28..32].copy_from_slice(&0x102u32.to_be_bytes());
        format13[32..36].copy_from_slice(&0x103u32.to_be_bytes());
        format13[36..40].copy_from_slice(&1u32.to_be_bytes());
        assert_eq!(validate_cmap_subtable(&format13, 0, 5), Ok(()));

        // Overlapping groups are ambiguous and must be rejected.
        format13[28..32].copy_from_slice(&0x101u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&format13, 0, 5),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_cmap_groups_outside_unicode_and_format_6_glyph_range() {
        let mut format12 = vec![0u8; 28];
        format12[0..2].copy_from_slice(&12u16.to_be_bytes());
        format12[4..8].copy_from_slice(&28u32.to_be_bytes());
        format12[12..16].copy_from_slice(&1u32.to_be_bytes());
        format12[16..20].copy_from_slice(&0x10_FFFFu32.to_be_bytes());
        format12[20..24].copy_from_slice(&0x11_0000u32.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&format12, 0, 5),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );

        let mut format6 = vec![0u8; 12];
        format6[0..2].copy_from_slice(&6u16.to_be_bytes());
        format6[2..4].copy_from_slice(&12u16.to_be_bytes());
        format6[6..8].copy_from_slice(&10u16.to_be_bytes());
        format6[8..10].copy_from_slice(&1u16.to_be_bytes());
        format6[10..12].copy_from_slice(&5u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&format6, 0, 5),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_14_selector_and_rejects_bad_records() {
        let mut cmap = vec![0u8; 21];
        cmap[0..2].copy_from_slice(&14u16.to_be_bytes());
        cmap[2..6].copy_from_slice(&21u32.to_be_bytes());
        cmap[6..10].copy_from_slice(&1u32.to_be_bytes());
        cmap[10..13].copy_from_slice(&[0x00, 0xFE, 0x0F]);
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));
        cmap[10..13].copy_from_slice(&[0x00, 0x00, 0x41]);
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
        cmap[10..13].copy_from_slice(&[0x00, 0xFE, 0x0F]);
        cmap[13..17].copy_from_slice(&u32::MAX.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn validates_format_14_default_ranges_and_nondefault_glyphs() {
        let mut cmap = vec![0u8; 36];
        cmap[0..2].copy_from_slice(&14u16.to_be_bytes());
        cmap[2..6].copy_from_slice(&36u32.to_be_bytes());
        cmap[6..10].copy_from_slice(&1u32.to_be_bytes());
        cmap[10..13].copy_from_slice(&[0x00, 0xFE, 0x0F]);
        cmap[13..17].copy_from_slice(&21u32.to_be_bytes());
        cmap[17..21].copy_from_slice(&29u32.to_be_bytes());
        cmap[21..25].copy_from_slice(&1u32.to_be_bytes());
        cmap[25..28].copy_from_slice(&[0x00, 0x27, 0x64]);
        cmap[29..33].copy_from_slice(&1u32.to_be_bytes());
        cmap[33..36].copy_from_slice(&[0x00, 0x27, 0x65]);
        cmap.extend_from_slice(&1u16.to_be_bytes());
        let len = cmap.len();
        cmap[2..6].copy_from_slice(&(len as u32).to_be_bytes());
        assert_eq!(validate_cmap_subtable(&cmap, 0, 2), Ok(()));
        let mapping_glyph = cmap.len() - 2;
        cmap[mapping_glyph..].copy_from_slice(&2u16.to_be_bytes());
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_format_14_surrogate_ranges_and_unsorted_selectors() {
        let mut cmap = vec![0u8; 36];
        cmap[0..2].copy_from_slice(&14u16.to_be_bytes());
        cmap[2..6].copy_from_slice(&36u32.to_be_bytes());
        cmap[6..10].copy_from_slice(&1u32.to_be_bytes());
        cmap[10..13].copy_from_slice(&[0x00, 0xFE, 0x0F]);
        cmap[13..17].copy_from_slice(&21u32.to_be_bytes());
        cmap[21..25].copy_from_slice(&1u32.to_be_bytes());
        cmap[25..28].copy_from_slice(&[0x00, 0xD7, 0xFF]);
        cmap[28] = 1;
        assert_eq!(
            validate_cmap_subtable(&cmap, 0, 2),
            Err(FontError::InvalidCoreTable(*b"cmap"))
        );
    }

    #[test]
    fn rejects_truncated_and_unknown_cmap_subtables() {
        let mut bytes = font_with_core_tables();
        // cmap is the fifth table; its subtable claims to exceed the table.
        let cmap_offset = 12 + 7 * 16 + 54 + 6 + 36 + 6;
        bytes[cmap_offset + 14..cmap_offset + 16].copy_from_slice(&u16::MAX.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::InvalidCoreTable(*b"cmap")
        );

        let mut bytes = font_with_core_tables();
        let cmap_offset = 12 + 7 * 16 + 54 + 6 + 36 + 6;
        bytes[cmap_offset + 12..cmap_offset + 14].copy_from_slice(&99u16.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::UnsupportedCmapFormat(99)
        );
    }

    #[test]
    fn rejects_overlapping_table_ranges() {
        let mut bytes = vec![0u8; 52];
        bytes[0..4].copy_from_slice(&[0, 1, 0, 0]);
        bytes[4..6].copy_from_slice(&2u16.to_be_bytes());
        bytes[12..16].copy_from_slice(b"one ");
        bytes[20..24].copy_from_slice(&44u32.to_be_bytes());
        bytes[24..28].copy_from_slice(&4u32.to_be_bytes());
        bytes[28..32].copy_from_slice(b"two ");
        bytes[36..40].copy_from_slice(&46u32.to_be_bytes());
        bytes[40..44].copy_from_slice(&4u32.to_be_bytes());
        assert!(matches!(
            FontData::from_bytes(bytes),
            Err(FontError::OverlappingTables { .. })
        ));
    }

    #[test]
    fn rejects_malformed_simple_glyph_header_and_endpoints() {
        let mut bytes = font_with_core_tables();
        bytes.resize(bytes.len() + 9, 0);
        let glyf_record = 12 + 6 * 16;
        bytes[glyf_record + 12..glyf_record + 16].copy_from_slice(&10u32.to_be_bytes());
        let glyf_offset = 12 + 7 * 16 + 54 + 6 + 36 + 6 + 36 + 6;
        let loca_offset = glyf_offset - 6;
        // First glyph occupies ten bytes; its bounding box is inverted.
        bytes[loca_offset..loca_offset + 2].copy_from_slice(&0u16.to_be_bytes());
        bytes[loca_offset + 2..loca_offset + 4].copy_from_slice(&5u16.to_be_bytes());
        bytes[loca_offset + 4..loca_offset + 6].copy_from_slice(&5u16.to_be_bytes());
        bytes[glyf_offset..glyf_offset + 10].fill(0);
        bytes[glyf_offset + 2..glyf_offset + 4].copy_from_slice(&10i16.to_be_bytes());
        bytes[glyf_offset + 6..glyf_offset + 8].copy_from_slice(&0i16.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::InvalidGlyphData
        );
    }

    #[test]
    fn decodes_short_positive_negative_and_zero_coordinate_deltas() {
        // +5, -3, 0: short-vector flags use the axis-specific sign bit.
        let flags = [0x02 | 0x10, 0x02, 0x10];
        let mut cursor = 0;
        let coords = decode_coordinate_axis(&flags, &[5, 3], &mut cursor, 0x02, 0x10).unwrap();
        assert_eq!(coords, vec![5, 2, 2]);
        assert_eq!(cursor, 2);
    }

    #[test]
    fn decodes_signed_word_coordinate_deltas() {
        let flags = [0, 0];
        let bytes = [0x01, 0x2C, 0xFE, 0xD4]; // +300, -300
        let mut cursor = 0;
        let coords = decode_coordinate_axis(&flags, &bytes, &mut cursor, 0x02, 0x10).unwrap();
        assert_eq!(coords, vec![300, 0]);
        assert_eq!(cursor, 4);
    }

    #[test]
    fn rejects_truncated_coordinate_stream_and_accumulator_overflow() {
        let flags = [0, 0];
        let mut cursor = 0;
        assert_eq!(
            decode_coordinate_axis(&flags, &[0, 1], &mut cursor, 0x02, 0x10),
            Err(FontError::InvalidGlyphData)
        );

        let flags = [0, 0];
        let bytes = [0x7F, 0xFF, 0x00, 0x01];
        let mut cursor = 0;
        assert_eq!(
            decode_coordinate_axis(&flags, &bytes, &mut cursor, 0x02, 0x10),
            Err(FontError::InvalidGlyphData)
        );
    }

    #[test]
    fn builds_quadratic_contour_from_off_curve_points() {
        let points = [
            GlyphPoint {
                x: 0,
                y: 0,
                on_curve: true,
            },
            GlyphPoint {
                x: 10,
                y: 20,
                on_curve: false,
            },
            GlyphPoint {
                x: 20,
                y: 0,
                on_curve: true,
            },
        ];
        let mut commands = Vec::new();
        append_contour_commands(&points, &mut commands).unwrap();
        assert_eq!(commands[0], PathCommand::MoveTo { x: 0, y: 0 });
        assert!(commands.contains(&PathCommand::QuadraticTo {
            control_x: 10,
            control_y: 20,
            x: 20,
            y: 0
        }));
        assert_eq!(commands.last(), Some(&PathCommand::Close));
    }

    #[test]
    fn handles_all_contour_start_and_end_curve_combinations() {
        let on = |x, y| GlyphPoint {
            x,
            y,
            on_curve: true,
        };
        let off = |x, y| GlyphPoint {
            x,
            y,
            on_curve: false,
        };

        // First off-curve, last on-curve: start at the last point.
        let mut commands = Vec::new();
        append_contour_commands(&[off(4, 8), on(12, 0)], &mut commands).unwrap();
        assert_eq!(commands[0], PathCommand::MoveTo { x: 12, y: 0 });
        assert_eq!(
            commands[1],
            PathCommand::QuadraticTo {
                control_x: 4,
                control_y: 8,
                x: 12,
                y: 0
            }
        );
        assert_eq!(commands.last(), Some(&PathCommand::Close));

        // First on-curve, last off-curve: close with a quadratic segment.
        commands.clear();
        append_contour_commands(&[on(0, 0), off(4, 8)], &mut commands).unwrap();
        assert_eq!(commands[0], PathCommand::MoveTo { x: 0, y: 0 });
        assert_eq!(
            commands[1],
            PathCommand::QuadraticTo {
                control_x: 4,
                control_y: 8,
                x: 0,
                y: 0
            }
        );

        // Both endpoints off-curve: their implied midpoint is the start.
        commands.clear();
        append_contour_commands(&[off(0, 0), off(10, 0)], &mut commands).unwrap();
        assert_eq!(commands[0], PathCommand::MoveTo { x: 5, y: 0 });
        assert_eq!(
            commands
                .iter()
                .filter(|command| matches!(command, PathCommand::QuadraticTo { .. }))
                .count(),
            2
        );
        assert_eq!(commands.last(), Some(&PathCommand::Close));
    }

    #[test]
    fn handles_degenerate_one_and_two_point_contours_without_panicking() {
        let on = |x, y| GlyphPoint {
            x,
            y,
            on_curve: true,
        };
        let off = |x, y| GlyphPoint {
            x,
            y,
            on_curve: false,
        };
        let mut commands = Vec::new();

        append_contour_commands(&[on(3, -2)], &mut commands).unwrap();
        assert_eq!(
            commands,
            vec![
                PathCommand::MoveTo { x: 3, y: -2 },
                PathCommand::LineTo { x: 3, y: -2 },
                PathCommand::Close,
            ]
        );

        commands.clear();
        append_contour_commands(&[off(3, -2)], &mut commands).unwrap();
        assert_eq!(
            commands,
            vec![
                PathCommand::MoveTo { x: 3, y: -2 },
                PathCommand::QuadraticTo {
                    control_x: 3,
                    control_y: -2,
                    x: 3,
                    y: -2
                },
                PathCommand::Close,
            ]
        );

        commands.clear();
        append_contour_commands(&[on(0, 0), on(8, 0)], &mut commands).unwrap();
        assert_eq!(
            commands,
            vec![
                PathCommand::MoveTo { x: 0, y: 0 },
                PathCommand::LineTo { x: 8, y: 0 },
                PathCommand::LineTo { x: 0, y: 0 },
                PathCommand::Close,
            ]
        );
    }

    #[test]
    fn rejects_composite_outline_until_component_expansion_exists() {
        let glyph = [0xFF, 0xFF, 0, 0, 0, 0, 0, 0, 0, 0];
        assert_eq!(
            parse_simple_glyph_outline(&glyph),
            Err(FontError::CompositeOutlineUnsupported)
        );
    }

    #[test]
    fn rejects_composite_glyph_cycles() {
        let graph = vec![vec![1], vec![0]];
        assert_eq!(
            validate_composite_graph(&graph),
            Err(FontError::CompositeCycle)
        );
    }

    #[test]
    fn accepts_acyclic_composite_graph() {
        let graph = vec![vec![1, 2], vec![3], vec![], vec![]];
        assert_eq!(validate_composite_graph(&graph), Ok(()));
    }

    #[test]
    fn rejects_composite_depth_over_limit() {
        let graph: Vec<Vec<u16>> = (0..=MAX_COMPOSITE_DEPTH)
            .map(|index| {
                if index == MAX_COMPOSITE_DEPTH {
                    Vec::new()
                } else {
                    vec![(index + 1) as u16]
                }
            })
            .collect();
        assert_eq!(
            validate_composite_graph(&graph),
            Err(FontError::CompositeDepthExceeded)
        );
    }

    #[test]
    fn rejects_invalid_loca_offsets() {
        let mut bytes = font_with_core_tables();
        // Locate the loca table payload and make its final offset exceed glyf.
        let loca_offset = 12 + 7 * 16 + 54 + 6 + 36 + 6 + 36;
        bytes[loca_offset + 4..loca_offset + 6].copy_from_slice(&10u16.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::InvalidCoreTable(*b"loca")
        );
    }

    #[test]
    fn rejects_invalid_units_per_em_and_short_hmtx() {
        let mut bytes = font_with_core_tables();
        // head begins immediately after the 5-record directory.
        let head_offset = 12 + 7 * 16;
        bytes[head_offset + 18..head_offset + 20].copy_from_slice(&1u16.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::InvalidCoreTable(*b"head")
        );

        let mut bytes = font_with_core_tables();
        // hmtx is the fourth table; shrink its declared length to zero.
        let hmtx_record = 12 + 3 * 16;
        bytes[hmtx_record + 12..hmtx_record + 16].copy_from_slice(&0u32.to_be_bytes());
        let font = FontData::from_bytes(bytes).unwrap();
        assert_eq!(
            font.validate_core_tables().unwrap_err(),
            FontError::InvalidCoreTable(*b"hmtx")
        );
    }

    #[test]
    fn accepts_bounded_sfnt_directory_and_returns_table_slice() {
        let font = FontData::from_bytes(minimal_font()).unwrap();
        assert_eq!(font.flavor(), SfntFlavor::TrueType);
        assert_eq!(font.table(*b"name"), Some(&b"test"[..]));
    }

    #[test]
    fn rejects_truncated_header_and_directory() {
        assert_eq!(
            FontData::from_bytes(vec![0; 8]).unwrap_err(),
            FontError::TruncatedHeader
        );
        let mut bytes = minimal_font();
        bytes.truncate(20);
        assert_eq!(
            FontData::from_bytes(bytes).unwrap_err(),
            FontError::TruncatedDirectory
        );
    }

    #[test]
    fn rejects_unsupported_containers() {
        let mut bytes = minimal_font();
        bytes[0..4].copy_from_slice(b"wOF2");
        assert_eq!(
            FontData::from_bytes(bytes).unwrap_err(),
            FontError::UnsupportedContainer
        );
    }

    #[test]
    fn rejects_table_ranges_outside_input() {
        let mut bytes = minimal_font();
        bytes[20..24].copy_from_slice(&u32::MAX.to_be_bytes());
        assert!(matches!(
            FontData::from_bytes(bytes),
            Err(FontError::TableOutOfBounds { .. })
        ));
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
        assert_eq!(
            FontData::from_bytes(bytes).unwrap_err(),
            FontError::DuplicateTableTag(*b"name")
        );
    }

    #[test]
    fn rejects_zero_and_excessive_table_counts() {
        let mut bytes = minimal_font();
        bytes[4..6].copy_from_slice(&0u16.to_be_bytes());
        assert_eq!(
            FontData::from_bytes(bytes).unwrap_err(),
            FontError::EmptyDirectory
        );
        let mut bytes = minimal_font();
        bytes[4..6].copy_from_slice(&257u16.to_be_bytes());
        assert!(matches!(
            FontData::from_bytes(bytes),
            Err(FontError::TooManyTables { .. })
        ));
    }
}
