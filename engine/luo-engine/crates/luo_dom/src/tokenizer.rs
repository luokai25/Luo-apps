//! A small, explicit HTML-like tokenizer foundation.
//!
//! This is not the HTML Living Standard tokenizer. It deliberately omits
//! character-reference decoding, raw-text states, script-data states,
//! foreign-content states, and several error-recovery rules.

use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Token {
    Doctype(String),
    StartTag {
        name: String,
        attributes: Vec<(String, String)>,
        self_closing: bool,
    },
    EndTag {
        name: String,
    },
    Comment(String),
    Text(String),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TokenizeError {
    InputTooLarge,
    TooManyTokens,
    TooManyAttributes,
    UnterminatedComment,
    UnterminatedTag,
    MalformedTag,
}

pub const MAX_HTML_INPUT_BYTES: usize = 4 * 1024 * 1024;
pub const MAX_HTML_TOKENS: usize = 100_000;
pub const MAX_ATTRIBUTES_PER_TAG: usize = 256;

impl fmt::Display for TokenizeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InputTooLarge => write!(f, "HTML input exceeds the configured byte limit"),
            Self::TooManyTokens => write!(f, "HTML input exceeds the configured token limit"),
            Self::TooManyAttributes => write!(f, "tag exceeds the configured attribute limit"),
            Self::UnterminatedComment => write!(f, "unterminated comment"),
            Self::UnterminatedTag => write!(f, "unterminated tag"),
            Self::MalformedTag => write!(f, "malformed tag"),
        }
    }
}

impl std::error::Error for TokenizeError {}

/// Tokenizes a deliberately limited HTML-like input into structural tokens.
///
/// Text is preserved as UTF-8. Attribute values are not entity-decoded.
/// Malformed constructs return an error rather than attempting full HTML
/// parser error recovery.
pub fn tokenize(input: &str) -> Result<Vec<Token>, TokenizeError> {
    if input.len() > MAX_HTML_INPUT_BYTES {
        return Err(TokenizeError::InputTooLarge);
    }
    let bytes = input.as_bytes();
    let mut tokens = Vec::new();
    let mut cursor = 0;
    let mut raw_text_tag: Option<String> = None;

    while cursor < bytes.len() {
        if let Some(tag) = raw_text_tag.take() {
            match find_raw_text_end(input, cursor, &tag) {
                Some(end) => {
                    if end > cursor {
                        push_token(&mut tokens, Token::Text(input[cursor..end].to_string()))?;
                    }
                    cursor = end;
                }
                None => {
                    push_token(&mut tokens, Token::Text(input[cursor..].to_string()))?;
                    cursor = bytes.len();
                    continue;
                }
            }
        }

        let rest = &bytes[cursor..];

        if rest.starts_with(b"<!--") {
            let comment_start = cursor + 4;
            let relative_end = input[comment_start..]
                .find("-->")
                .ok_or(TokenizeError::UnterminatedComment)?;
            let comment_end = comment_start + relative_end;
            push_token(
                &mut tokens,
                Token::Comment(input[comment_start..comment_end].to_string()),
            )?;
            cursor = comment_end + 3;
            continue;
        }

        if starts_with_ignore_ascii_case(rest, b"<!doctype") {
            let end = find_tag_end(bytes, cursor + 2)?;
            push_token(
                &mut tokens,
                Token::Doctype(input[cursor + 2..end].trim().to_string()),
            )?;
            cursor = end + 1;
            continue;
        }

        if rest.starts_with(b"</") {
            let end = find_tag_end(bytes, cursor + 2)?;
            let raw_name = input[cursor + 2..end].trim();
            let name = raw_name
                .split_whitespace()
                .next()
                .filter(|value| !value.is_empty())
                .ok_or(TokenizeError::MalformedTag)?
                .to_ascii_lowercase();
            if !valid_name(&name) {
                return Err(TokenizeError::MalformedTag);
            }
            push_token(&mut tokens, Token::EndTag { name })?;
            cursor = end + 1;
            continue;
        }

        if rest.first() == Some(&b'<') && rest.get(1).is_some_and(u8::is_ascii_alphabetic) {
            let end = find_tag_end(bytes, cursor + 1)?;
            let parsed = parse_start_tag(&input[cursor + 1..end])?;
            let enters_raw_text =
                !parsed.self_closing && matches!(parsed.name.as_str(), "script" | "style");
            let raw_text_name = enters_raw_text.then(|| parsed.name.clone());
            push_token(
                &mut tokens,
                Token::StartTag {
                    name: parsed.name,
                    attributes: parsed.attributes,
                    self_closing: parsed.self_closing,
                },
            )?;
            if let Some(name) = raw_text_name {
                raw_text_tag = Some(name);
            }
            cursor = end + 1;
            continue;
        }

        if rest.first() == Some(&b'<') {
            push_token(&mut tokens, Token::Text("<".to_string()))?;
            cursor += 1;
            continue;
        }

        let next = rest
            .iter()
            .position(|byte| *byte == b'<')
            .unwrap_or(rest.len());
        push_token(
            &mut tokens,
            Token::Text(decode_character_references(&input[cursor..cursor + next])),
        )?;
        cursor += next;
    }

    Ok(tokens)
}

fn find_raw_text_end(input: &str, start: usize, tag: &str) -> Option<usize> {
    let bytes = input.as_bytes();
    let needle_len = tag.len().checked_add(2)?;
    if bytes.len() < needle_len || start > bytes.len() - needle_len {
        return None;
    }

    for index in start..=bytes.len() - needle_len {
        if bytes[index] != b'<' || bytes[index + 1] != b'/' {
            continue;
        }
        let name_start = index + 2;
        let name_end = name_start + tag.len();
        if !bytes[name_start..name_end].eq_ignore_ascii_case(tag.as_bytes()) {
            continue;
        }
        let boundary = bytes.get(name_end).copied();
        if boundary.is_none_or(|byte| byte.is_ascii_whitespace() || byte == b'>' || byte == b'/') {
            return Some(index);
        }
    }
    None
}

fn push_token(tokens: &mut Vec<Token>, token: Token) -> Result<(), TokenizeError> {
    if tokens.len() >= MAX_HTML_TOKENS {
        return Err(TokenizeError::TooManyTokens);
    }
    tokens.push(token);
    Ok(())
}

fn starts_with_ignore_ascii_case(value: &[u8], prefix: &[u8]) -> bool {
    value.len() >= prefix.len() && value[..prefix.len()].eq_ignore_ascii_case(prefix)
}

fn find_tag_end(bytes: &[u8], mut cursor: usize) -> Result<usize, TokenizeError> {
    let mut quote = None;
    while cursor < bytes.len() {
        let byte = bytes[cursor];
        match (quote, byte) {
            (Some(active), current) if active == current => quote = None,
            (None, b'\'') | (None, b'"') => quote = Some(byte),
            (None, b'>') => return Ok(cursor),
            _ => {}
        }
        cursor += 1;
    }
    Err(TokenizeError::UnterminatedTag)
}

struct ParsedStartTag {
    name: String,
    attributes: Vec<(String, String)>,
    self_closing: bool,
}

fn parse_start_tag(raw: &str) -> Result<ParsedStartTag, TokenizeError> {
    let raw = raw.trim();
    let trailing_slash = raw.ends_with('/')
        && (raw.len() == 1
            || raw.as_bytes()[raw.len() - 2].is_ascii_whitespace()
            || matches!(raw.as_bytes()[raw.len() - 2], 39 | 34)
            || !raw[..raw.len() - 1].contains(char::is_whitespace));
    let (raw, self_closing) = if trailing_slash {
        (&raw[..raw.len() - 1], true)
    } else {
        (raw, false)
    };

    let bytes = raw.as_bytes();
    let mut cursor = 0;
    skip_spaces(bytes, &mut cursor);

    let name_start = cursor;
    while cursor < bytes.len() && !bytes[cursor].is_ascii_whitespace() {
        cursor += 1;
    }
    let name = raw[name_start..cursor].to_ascii_lowercase();
    if !valid_name(&name) {
        return Err(TokenizeError::MalformedTag);
    }

    let mut attributes = Vec::new();
    let mut parsed_attribute_count = 0usize;
    while cursor < bytes.len() {
        skip_spaces(bytes, &mut cursor);
        if cursor >= bytes.len() {
            break;
        }

        let attr_start = cursor;
        while cursor < bytes.len() && !bytes[cursor].is_ascii_whitespace() && bytes[cursor] != b'='
        {
            cursor += 1;
        }
        if attr_start == cursor {
            return Err(TokenizeError::MalformedTag);
        }
        let attr_name = raw[attr_start..cursor].to_ascii_lowercase();
        if !valid_attribute_name(&attr_name) {
            return Err(TokenizeError::MalformedTag);
        }
        parsed_attribute_count += 1;
        if parsed_attribute_count > MAX_ATTRIBUTES_PER_TAG {
            return Err(TokenizeError::TooManyAttributes);
        }

        skip_spaces(bytes, &mut cursor);
        let value = if cursor < bytes.len() && bytes[cursor] == b'=' {
            cursor += 1;
            skip_spaces(bytes, &mut cursor);
            if cursor >= bytes.len() {
                String::new()
            } else if matches!(bytes[cursor], b'\'' | b'"') {
                let quote = bytes[cursor];
                cursor += 1;
                let value_start = cursor;
                while cursor < bytes.len() && bytes[cursor] != quote {
                    cursor += 1;
                }
                if cursor >= bytes.len() {
                    return Err(TokenizeError::UnterminatedTag);
                }
                let value = decode_character_references(&raw[value_start..cursor]);
                cursor += 1;
                value
            } else {
                let value_start = cursor;
                while cursor < bytes.len() && !bytes[cursor].is_ascii_whitespace() {
                    cursor += 1;
                }
                decode_character_references(&raw[value_start..cursor])
            }
        } else {
            String::new()
        };

        // HTML drops later duplicate attributes; keep the first value.
        if !attributes
            .iter()
            .any(|(existing, _)| existing == &attr_name)
        {
            attributes.push((attr_name, value));
        }
    }

    Ok(ParsedStartTag {
        name,
        attributes,
        self_closing,
    })
}

/// Decode a deliberately small, explicit set of HTML character references.
/// Unknown or unterminated references are preserved verbatim. This is not a
/// complete HTML named-character-reference table.
fn decode_character_references(input: &str) -> String {
    let mut output = String::with_capacity(input.len());
    let mut cursor = 0;
    while let Some(relative_ampersand) = input[cursor..].find('&') {
        let ampersand = cursor + relative_ampersand;
        output.push_str(&input[cursor..ampersand]);
        let Some(relative_semicolon) = input[ampersand..].find(';') else {
            output.push_str(&input[ampersand..]);
            return output;
        };
        let semicolon = ampersand + relative_semicolon;
        if semicolon - ampersand > 32 {
            output.push('&');
            cursor = ampersand + 1;
            continue;
        }
        let reference = &input[ampersand + 1..semicolon];
        let decoded = match reference {
            "amp" => Some('&'),
            "lt" => Some('<'),
            "gt" => Some('>'),
            "quot" => Some('"'),
            "apos" => Some('\''),
            "nbsp" => Some('\u{00a0}'),
            "copy" => Some('\u{00a9}'),
            "reg" => Some('\u{00ae}'),
            "hellip" => Some('\u{2026}'),
            "mdash" => Some('\u{2014}'),
            "ndash" => Some('\u{2013}'),
            value if value.starts_with("#x") || value.starts_with("#X") => {
                u32::from_str_radix(&value[2..], 16)
                    .ok()
                    .and_then(char::from_u32)
            }
            value if value.starts_with('#') => {
                value[1..].parse::<u32>().ok().and_then(char::from_u32)
            }
            _ => None,
        };
        if let Some(character) = decoded.filter(|character| *character != '\0') {
            output.push(character);
        } else {
            output.push_str(&input[ampersand..=semicolon]);
        }
        cursor = semicolon + 1;
    }
    output.push_str(&input[cursor..]);
    output
}

fn skip_spaces(bytes: &[u8], cursor: &mut usize) {
    while *cursor < bytes.len() && bytes[*cursor].is_ascii_whitespace() {
        *cursor += 1;
    }
}

fn valid_name(name: &str) -> bool {
    !name.is_empty()
        && name
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b':' | b'_'))
}

fn valid_attribute_name(name: &str) -> bool {
    !name.is_empty()
        && !name
            .bytes()
            .any(|byte| matches!(byte, 0 | 34 | 39 | 60 | 62 | 47 | 61))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tokenizes_tags_text_and_attributes() {
        let tokens = tokenize(r#"<a href="https://example.test/a b" disabled>Hi</a>"#).unwrap();
        assert_eq!(
            tokens,
            vec![
                Token::StartTag {
                    name: "a".into(),
                    attributes: vec![
                        ("href".into(), "https://example.test/a b".into()),
                        ("disabled".into(), String::new()),
                    ],
                    self_closing: false,
                },
                Token::Text("Hi".into()),
                Token::EndTag { name: "a".into() },
            ]
        );
    }

    #[test]
    fn preserves_script_contents_as_raw_text() {
        assert_eq!(
            tokenize(r#"<script>if (a < b) { x = "<div>"; }</script><p>ok</p>"#).unwrap(),
            vec![
                Token::StartTag {
                    name: "script".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text(r#"if (a < b) { x = "<div>"; }"#.into()),
                Token::EndTag {
                    name: "script".into()
                },
                Token::StartTag {
                    name: "p".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text("ok".into()),
                Token::EndTag { name: "p".into() },
            ]
        );
    }

    #[test]
    fn preserves_style_contents_and_requires_exact_end_tag_name() {
        assert_eq!(
            tokenize("<style>a > b { color: red }</stylex>tail</style>").unwrap(),
            vec![
                Token::StartTag {
                    name: "style".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text("a > b { color: red }</stylex>tail".into()),
                Token::EndTag {
                    name: "style".into()
                },
            ]
        );
    }

    #[test]
    fn raw_text_end_tag_is_ascii_case_insensitive() {
        assert_eq!(
            tokenize("<script>1 < 2</ScRiPt>").unwrap(),
            vec![
                Token::StartTag {
                    name: "script".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text("1 < 2".into()),
                Token::EndTag {
                    name: "script".into()
                },
            ]
        );
    }

    #[test]
    fn keeps_first_duplicate_attribute_case_insensitively() {
        assert_eq!(
            tokenize("<a ID=first id=second>").unwrap()[0],
            Token::StartTag {
                name: "a".into(),
                attributes: vec![("id".into(), "first".into())],
                self_closing: false,
            }
        );
    }

    #[test]
    fn rejects_invalid_attribute_name_delimiters() {
        assert_eq!(tokenize("<a bad/name=x>"), Err(TokenizeError::MalformedTag));
        assert_eq!(tokenize("<a bad<name=x>"), Err(TokenizeError::MalformedTag));
    }

    #[test]
    fn keeps_slashes_inside_unquoted_values() {
        assert_eq!(
            tokenize("<a href=https://example.test/path>ok</a>").unwrap()[0],
            Token::StartTag {
                name: "a".into(),
                attributes: vec![("href".into(), "https://example.test/path".into())],
                self_closing: false,
            }
        );
    }

    #[test]
    fn recognizes_self_closing_tag_without_attributes() {
        assert_eq!(
            tokenize("<br/>").unwrap(),
            vec![Token::StartTag {
                name: "br".into(),
                attributes: Vec::new(),
                self_closing: true,
            }]
        );
    }

    #[test]
    fn tokenizes_comments_and_doctypes() {
        let tokens = tokenize("<!DOCTYPE html><!-- note -->").unwrap();
        assert_eq!(
            tokens,
            vec![
                Token::Doctype("DOCTYPE html".into()),
                Token::Comment(" note ".into()),
            ]
        );
    }

    #[test]
    fn decodes_common_named_and_numeric_character_references() {
        assert_eq!(
            tokenize("A&amp;B &lt;tag&gt; &#65; &#x1F680; &nbsp;").unwrap(),
            vec![Token::Text("A&B <tag> A 🚀 \u{00a0}".into())]
        );
    }

    #[test]
    fn decodes_character_references_in_attributes_before_policy_validation() {
        assert_eq!(
            tokenize("<a href=\"https://example.com/?a=1&amp;b=2\">x</a>").unwrap()[0],
            Token::StartTag {
                name: "a".into(),
                attributes: vec![("href".into(), "https://example.com/?a=1&b=2".into())],
                self_closing: false,
            }
        );
    }

    #[test]
    fn preserves_unknown_and_unterminated_character_references() {
        assert_eq!(
            tokenize("x &unknown; y &unfinished").unwrap(),
            vec![Token::Text("x &unknown; y &unfinished".into())]
        );
    }

    #[test]
    fn leaves_script_and_style_raw_text_character_references_unchanged() {
        assert_eq!(
            tokenize("<script>&amp;</script><style>&lt;</style>").unwrap(),
            vec![
                Token::StartTag {
                    name: "script".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text("&amp;".into()),
                Token::EndTag {
                    name: "script".into()
                },
                Token::StartTag {
                    name: "style".into(),
                    attributes: vec![],
                    self_closing: false
                },
                Token::Text("&lt;".into()),
                Token::EndTag {
                    name: "style".into()
                },
            ]
        );
    }

    #[test]
    fn preserves_utf8_text() {
        assert_eq!(
            tokenize("مرحبا Luo").unwrap(),
            vec![Token::Text("مرحبا Luo".into())]
        );
    }

    #[test]
    fn recognizes_self_closing_tags_with_space() {
        assert_eq!(
            tokenize("<img src=x />").unwrap(),
            vec![Token::StartTag {
                name: "img".into(),
                attributes: vec![("src".into(), "x".into())],
                self_closing: true,
            }]
        );
    }

    #[test]
    fn recognizes_self_closing_tag_after_quoted_attribute() {
        assert_eq!(
            tokenize(r#"<widget data-kind="demo"/>"#).unwrap(),
            vec![Token::StartTag {
                name: "widget".into(),
                attributes: vec![("data-kind".into(), "demo".into())],
                self_closing: true,
            }]
        );
    }

    #[test]
    fn does_not_treat_unquoted_value_slash_as_self_closing() {
        assert_eq!(
            tokenize("<a href=folder/>").unwrap()[0],
            Token::StartTag {
                name: "a".into(),
                attributes: vec![("href".into(), "folder/".into())],
                self_closing: false,
            }
        );
    }

    #[test]
    fn rejects_input_over_byte_limit() {
        let input = "x".repeat(MAX_HTML_INPUT_BYTES + 1);
        assert_eq!(tokenize(&input), Err(TokenizeError::InputTooLarge));
    }

    #[test]
    fn rejects_token_count_over_limit() {
        let input = "<x></x>".repeat((MAX_HTML_TOKENS / 2) + 1);
        assert_eq!(tokenize(&input), Err(TokenizeError::TooManyTokens));
    }

    #[test]
    fn rejects_too_many_attributes_on_one_tag() {
        let attributes = (0..=MAX_ATTRIBUTES_PER_TAG)
            .map(|index| format!(" a{index}=x"))
            .collect::<String>();
        assert_eq!(
            tokenize(&format!("<x{attributes}>")),
            Err(TokenizeError::TooManyAttributes)
        );
    }

    #[test]
    fn reports_unterminated_comment() {
        assert_eq!(
            tokenize("<!-- unfinished"),
            Err(TokenizeError::UnterminatedComment)
        );
    }

    #[test]
    fn reports_unterminated_tag() {
        assert_eq!(tokenize("<div"), Err(TokenizeError::UnterminatedTag));
    }
}
