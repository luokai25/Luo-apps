use cbor2::{de::Deserializer, Value};

const MAX_INPUT_BYTES: usize = 16 * 1024;
const MAX_NESTING_DEPTH: usize = 16;

/// Decodes the strict deterministic-CBOR subset proposed for Luo Mail.
///
/// This is an isolated evaluation spike, not production protocol code.
pub fn decode_profile_value(input: &[u8]) -> Result<Value, String> {
    if input.is_empty() {
        return Err("empty CBOR input".into());
    }
    if input.len() > MAX_INPUT_BYTES {
        return Err("CBOR input exceeds the profile byte limit".into());
    }

    cbor2::validate_slice(input).map_err(|_| "malformed CBOR or trailing data".to_string())?;

    let mut deserializer = Deserializer::from_slice_with_recursion_limit(input, MAX_NESTING_DEPTH);
    let mut value = <Value as serde::Deserialize>::deserialize(&mut deserializer)
        .map_err(|_| "CBOR decoding failed or nesting limit exceeded".to_string())?;

    validate_profile_shape(&value, 0)?;

    value
        .canonicalize()
        .map_err(|_| "duplicate or non-canonicalizable CBOR map key".to_string())?;

    let canonical = cbor2::to_canonical_vec(&value)
        .map_err(|_| "canonical CBOR encoding failed".to_string())?;
    if canonical.as_slice() != input {
        return Err("CBOR is valid but not RFC 8949 core deterministic encoding".into());
    }

    Ok(value)
}

fn validate_profile_shape(value: &Value, depth: usize) -> Result<(), String> {
    if depth > MAX_NESTING_DEPTH {
        return Err("CBOR nesting exceeds the profile limit".into());
    }

    match value {
        Value::Map(entries) => {
            for (key, child) in entries {
                if !matches!(key, Value::Integer(_)) {
                    return Err("profile maps require integer keys".into());
                }
                validate_profile_shape(child, depth + 1)?;
            }
        }
        Value::Array(items) => {
            for child in items {
                validate_profile_shape(child, depth + 1)?;
            }
        }
        Value::Tag(_, _) => return Err("CBOR tags are not allowed in this profile".into()),
        Value::Float(_) | Value::Simple(_) => {
            return Err("CBOR floats and simple values are not allowed in this profile".into())
        }
        Value::Integer(_) | Value::Bytes(_) | Value::Text(_) | Value::Bool(_) | Value::Null => {}
        #[allow(unreachable_patterns)]
        _ => return Err("unsupported CBOR value".into()),
    }

    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_core_deterministic_integer_map() {
        let input = [0xa2, 0x01, 0x14, 0x02, 0x42, 0xaa, 0xbb];
        let value = decode_profile_value(&input).expect("valid deterministic map");
        assert!(matches!(value, Value::Map(_)));
    }

    #[test]
    fn rejects_non_shortest_integer() {
        assert!(decode_profile_value(&[0x18, 0x01]).is_err());
    }

    #[test]
    fn rejects_unsorted_map_keys() {
        assert!(decode_profile_value(&[0xa2, 0x02, 0x00, 0x01, 0x00]).is_err());
    }

    #[test]
    fn rejects_duplicate_map_keys() {
        assert!(decode_profile_value(&[0xa2, 0x01, 0x00, 0x01, 0x01]).is_err());
    }

    #[test]
    fn rejects_indefinite_length_array() {
        assert!(decode_profile_value(&[0x9f, 0x01, 0xff]).is_err());
    }

    #[test]
    fn rejects_trailing_item() {
        assert!(decode_profile_value(&[0x01, 0x02]).is_err());
    }

    #[test]
    fn rejects_invalid_utf8_text() {
        assert!(decode_profile_value(&[0x61, 0xff]).is_err());
    }

    #[test]
    fn rejects_non_integer_map_keys() {
        assert!(decode_profile_value(&[0xa1, 0x61, b'a', 0x00]).is_err());
    }

    #[test]
    fn rejects_forged_oversized_declared_string() {
        assert!(decode_profile_value(&[0x5a, 0xff, 0xff, 0xff, 0xff]).is_err());
    }

    #[test]
    fn rejects_tags_and_floats() {
        assert!(decode_profile_value(&[0xc0, 0x00]).is_err());
        assert!(decode_profile_value(&[0xf9, 0x3c, 0x00]).is_err());
    }

    #[test]
    fn rejects_excessive_nesting() {
        let mut input = vec![0x81; MAX_NESTING_DEPTH + 1];
        input.push(0x00);
        assert!(decode_profile_value(&input).is_err());
    }

    #[test]
    fn rejects_oversized_input_before_decoding() {
        let input = vec![0x00; MAX_INPUT_BYTES + 1];
        assert!(decode_profile_value(&input).is_err());
    }
}
