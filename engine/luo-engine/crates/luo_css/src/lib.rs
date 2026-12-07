//! Experimental CSS tokenizer foundation for Luo Engine.
//!
//! This is intentionally a small tokenizer subset, not a complete CSS Syntax
//! Level 3 implementation. It preserves source text and byte offsets, but does
//! not yet decode CSS escapes, perform numeric normalization, or implement
//! parser-level error recovery.

use std::fmt;

const MAX_INPUT_BYTES: usize = 1_048_576;
const MAX_TOKENS: usize = 100_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Token {
    pub kind: TokenKind,
    /// Inclusive UTF-8 byte offset in the original input.
    pub start: usize,
    /// Exclusive UTF-8 byte offset in the original input.
    pub end: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TokenKind {
    Ident(String),
    Function(String),
    AtKeyword(String),
    Hash(String),
    String(String),
    Number(String),
    Percentage(String),
    Dimension { number: String, unit: String },
    Whitespace,
    Colon,
    Semicolon,
    Comma,
    OpenCurly,
    CloseCurly,
    OpenParen,
    CloseParen,
    OpenSquare,
    CloseSquare,
    Delim(char),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum TokenizeError {
    UnterminatedString { offset: usize },
    NewlineInString { offset: usize },
    UnterminatedComment { offset: usize },
    InputTooLarge { size: usize, max: usize },
    TooManyTokens { max: usize },
}

impl fmt::Display for TokenizeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::UnterminatedString { offset } => write!(f, "unterminated string at byte {offset}"),
            Self::NewlineInString { offset } => write!(f, "newline in string at byte {offset}"),
            Self::UnterminatedComment { offset } => write!(f, "unterminated comment at byte {offset}"),
            Self::InputTooLarge { size, max } => write!(f, "CSS input is {size} bytes; limit is {max}"),
            Self::TooManyTokens { max } => write!(f, "CSS token limit exceeded ({max})"),
        }
    }
}

impl std::error::Error for TokenizeError {}

/// Tokenizes common CSS syntax while retaining exact source byte ranges.
///
/// Comments are discarded. Consecutive whitespace is emitted as one token.
pub fn tokenize(input: &str) -> Result<Vec<Token>, TokenizeError> {
    if input.len() > MAX_INPUT_BYTES {
        return Err(TokenizeError::InputTooLarge {
            size: input.len(),
            max: MAX_INPUT_BYTES,
        });
    }

    let bytes = input.as_bytes();
    let mut tokens = Vec::new();
    let mut i = 0;

    while i < bytes.len() {
        if tokens.len() >= MAX_TOKENS {
            return Err(TokenizeError::TooManyTokens { max: MAX_TOKENS });
        }

        let start = i;
        let b = bytes[i];

        if b.is_ascii_whitespace() {
            i += 1;
            while i < bytes.len() && bytes[i].is_ascii_whitespace() { i += 1; }
            push(&mut tokens, TokenKind::Whitespace, start, i);
            continue;
        }

        if bytes[i..].starts_with(b"/*") {
            let Some(relative) = input[i + 2..].find("*/") else {
                return Err(TokenizeError::UnterminatedComment { offset: i });
            };
            i = i + 2 + relative + 2;
            continue;
        }

        if b == b'\'' || b == b'"' {
            let quote = b;
            i += 1;
            let mut value = String::new();
            while i < bytes.len() && bytes[i] != quote {
                if bytes[i] == b'\n' || bytes[i] == b'\r' || bytes[i] == 0x0c {
                    return Err(TokenizeError::NewlineInString { offset: i });
                }
                if bytes[i] == b'\\' {
                    if i + 1 < bytes.len() && matches!(bytes[i + 1], b'\n' | b'\r' | 0x0c) {
                        i += 1;
                        if bytes[i] == b'\r' && i + 1 < bytes.len() && bytes[i + 1] == b'\n' {
                            i += 2;
                        } else {
                            i += 1;
                        }
                        continue;
                    }
                    if i + 1 < bytes.len() {
                        value.push(consume_escape(input, &mut i));
                        continue;
                    }
                }
                {
                    let ch = input[i..].chars().next().expect("valid UTF-8 boundary");
                    value.push(ch);
                    i += ch.len_utf8();
                }
            }
            if i >= bytes.len() {
                return Err(TokenizeError::UnterminatedString { offset: start });
            }
            i += 1;
            push(&mut tokens, TokenKind::String(value), start, i);
            continue;
        }

        if b == b'@' && would_start_ident(bytes, i + 1) {
            i += 1;
            let name = consume_name(input, &mut i);
            push(&mut tokens, TokenKind::AtKeyword(name), start, i);
            continue;
        }

        if b == b'#' && i + 1 < bytes.len() && (is_name_byte(bytes[i + 1]) || valid_escape(bytes, i + 1)) {
            i += 1;
            let name = consume_name(input, &mut i);
            push(&mut tokens, TokenKind::Hash(name), start, i);
            continue;
        }

        if would_start_number(bytes, i) {
            let number = consume_number(input, &mut i);
            if i < bytes.len() && bytes[i] == b'%' {
                i += 1;
                push(&mut tokens, TokenKind::Percentage(number), start, i);
            } else if would_start_ident(bytes, i) {
                let unit = consume_name(input, &mut i);
                push(&mut tokens, TokenKind::Dimension { number, unit }, start, i);
            } else {
                push(&mut tokens, TokenKind::Number(number), start, i);
            }
            continue;
        }

        if would_start_ident(bytes, i) {
            let name = consume_name(input, &mut i);
            if i < bytes.len() && bytes[i] == b'(' {
                i += 1;
                push(&mut tokens, TokenKind::Function(name), start, i);
            } else {
                push(&mut tokens, TokenKind::Ident(name), start, i);
            }
            continue;
        }

        let kind = match b {
            b':' => TokenKind::Colon,
            b';' => TokenKind::Semicolon,
            b',' => TokenKind::Comma,
            b'{' => TokenKind::OpenCurly,
            b'}' => TokenKind::CloseCurly,
            b'(' => TokenKind::OpenParen,
            b')' => TokenKind::CloseParen,
            b'[' => TokenKind::OpenSquare,
            b']' => TokenKind::CloseSquare,
            _ => {
                let ch = input[i..].chars().next().expect("valid UTF-8 boundary");
                i += ch.len_utf8();
                push(&mut tokens, TokenKind::Delim(ch), start, i);
                continue;
            }
        };
        i += 1;
        push(&mut tokens, kind, start, i);
    }

    Ok(tokens)
}

fn push(tokens: &mut Vec<Token>, kind: TokenKind, start: usize, end: usize) {
    tokens.push(Token { kind, start, end });
}

fn is_name_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || b >= 0x80 || matches!(b, b'-' | b'_')
}

fn is_name_start_byte(b: u8) -> bool {
    b.is_ascii_alphabetic() || b == b'_' || b >= 0x80
}

fn valid_escape(bytes: &[u8], i: usize) -> bool {
    i + 1 < bytes.len()
        && bytes[i] == b'\\'
        && !matches!(bytes[i + 1], b'\n' | b'\r' | 0x0c)
}

fn would_start_ident(bytes: &[u8], i: usize) -> bool {
    if i >= bytes.len() { return false; }
    match bytes[i] {
        b'-' => i + 1 < bytes.len()
            && (bytes[i + 1] == b'-' || is_name_start_byte(bytes[i + 1]) || valid_escape(bytes, i + 1)),
        b if is_name_start_byte(b) => true,
        b'\\' => valid_escape(bytes, i),
        _ => false,
    }
}

fn would_start_number(bytes: &[u8], i: usize) -> bool {
    if i >= bytes.len() { return false; }
    match bytes[i] {
        b'+' | b'-' => i + 1 < bytes.len() && (bytes[i + 1].is_ascii_digit() || (bytes[i + 1] == b'.' && i + 2 < bytes.len() && bytes[i + 2].is_ascii_digit())),
        b'.' => i + 1 < bytes.len() && bytes[i + 1].is_ascii_digit(),
        b'0'..=b'9' => true,
        _ => false,
    }
}

fn consume_number(input: &str, i: &mut usize) -> String {
    let bytes = input.as_bytes();
    let start = *i;
    if *i < bytes.len() && matches!(bytes[*i], b'+' | b'-') { *i += 1; }
    while *i < bytes.len() && bytes[*i].is_ascii_digit() { *i += 1; }
    if *i + 1 < bytes.len() && bytes[*i] == b'.' && bytes[*i + 1].is_ascii_digit() {
        *i += 1;
        while *i < bytes.len() && bytes[*i].is_ascii_digit() { *i += 1; }
    }
    if *i < bytes.len() && matches!(bytes[*i], b'e' | b'E') {
        let mut exp = *i + 1;
        if exp < bytes.len() && matches!(bytes[exp], b'+' | b'-') { exp += 1; }
        let digits = exp;
        while exp < bytes.len() && bytes[exp].is_ascii_digit() { exp += 1; }
        if exp > digits { *i = exp; }
    }
    input[start..*i].to_string()
}

fn consume_name(input: &str, i: &mut usize) -> String {
    let bytes = input.as_bytes();
    let mut value = String::new();
    while *i < bytes.len() {
        if is_name_byte(bytes[*i]) {
            let ch = input[*i..].chars().next().expect("valid UTF-8 boundary");
            value.push(ch);
            *i += ch.len_utf8();
        } else if valid_escape(bytes, *i) {
            value.push(consume_escape(input, i));
        } else {
            break;
        }
    }
    value
}

/// Decode one CSS escape. Invalid scalar values become U+FFFD.
fn consume_escape(input: &str, i: &mut usize) -> char {
    let bytes = input.as_bytes();
    debug_assert!(*i < bytes.len() && bytes[*i] == b'\\');
    *i += 1;
    if *i >= bytes.len() { return '\u{fffd}'; }

    if bytes[*i].is_ascii_hexdigit() {
        let mut value = 0u32;
        let mut digits = 0;
        while *i < bytes.len() && digits < 6 && bytes[*i].is_ascii_hexdigit() {
            value = value.saturating_mul(16)
                .saturating_add((bytes[*i] as char).to_digit(16).unwrap_or(0));
            *i += 1;
            digits += 1;
        }
        if *i < bytes.len() && bytes[*i].is_ascii_whitespace() {
            if bytes[*i] == b'\r' && *i + 1 < bytes.len() && bytes[*i + 1] == b'\n' {
                *i += 2;
            } else { *i += 1; }
        }
        return char::from_u32(value).filter(|ch| *ch != '\0').unwrap_or('\u{fffd}');
    }

    let ch = input[*i..].chars().next().expect("valid UTF-8 boundary");
    *i += ch.len_utf8();
    if ch == '\0' { '\u{fffd}' } else { ch }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(input: &str) -> Vec<TokenKind> {
        tokenize(input).unwrap().into_iter().map(|token| token.kind).collect()
    }

    #[test]
    fn tokenizes_basic_rule() {
        assert_eq!(kinds("p { color: red; }"), vec![
            TokenKind::Ident("p".into()), TokenKind::Whitespace, TokenKind::OpenCurly,
            TokenKind::Whitespace, TokenKind::Ident("color".into()), TokenKind::Colon,
            TokenKind::Whitespace, TokenKind::Ident("red".into()), TokenKind::Semicolon,
            TokenKind::Whitespace, TokenKind::CloseCurly,
        ]);
    }

    #[test]
    fn tokenizes_at_rules_hashes_functions_and_dimensions() {
        assert_eq!(kinds("@media #hero { width: calc(100% - 2px); }"), vec![
            TokenKind::AtKeyword("media".into()), TokenKind::Whitespace, TokenKind::Hash("hero".into()),
            TokenKind::Whitespace, TokenKind::OpenCurly, TokenKind::Whitespace,
            TokenKind::Ident("width".into()), TokenKind::Colon, TokenKind::Whitespace,
            TokenKind::Function("calc".into()), TokenKind::Percentage("100".into()),
            TokenKind::Whitespace, TokenKind::Delim('-'), TokenKind::Whitespace,
            TokenKind::Dimension { number: "2".into(), unit: "px".into() },
            TokenKind::CloseParen, TokenKind::Semicolon, TokenKind::Whitespace, TokenKind::CloseCurly,
        ]);
    }

    #[test]
    fn discards_comments_and_preserves_byte_ranges() {
        let tokens = tokenize("a/*x*/: 1").unwrap();
        assert_eq!(tokens[0].kind, TokenKind::Ident("a".into()));
        assert_eq!(&"a/*x*/: 1"[tokens[0].start..tokens[0].end], "a");
        assert_eq!(tokens[1].kind, TokenKind::Colon);
    }

    #[test]
    fn handles_quoted_strings() {
        assert_eq!(kinds("content: \"Luo\";"), vec![
            TokenKind::Ident("content".into()), TokenKind::Colon, TokenKind::Whitespace,
            TokenKind::String("Luo".into()), TokenKind::Semicolon,
        ]);
    }

    #[test]
    fn rejects_unterminated_strings_and_comments() {
        assert_eq!(tokenize("\"unfinished"), Err(TokenizeError::UnterminatedString { offset: 0 }));
        assert_eq!(tokenize("/* unfinished"), Err(TokenizeError::UnterminatedComment { offset: 0 }));
    }

    #[test]
    fn preserves_non_ascii_identifiers() {
        assert_eq!(kinds("مرحبا"), vec![TokenKind::Ident("مرحبا".into())]);
    }

    #[test]
    fn distinguishes_hyphen_delimiters_from_identifiers() {
        assert_eq!(
            kinds("calc(100% - 2px) --custom -webkit-test"),
            vec![
                TokenKind::Function("calc".into()),
                TokenKind::Percentage("100".into()),
                TokenKind::Whitespace,
                TokenKind::Delim('-'),
                TokenKind::Whitespace,
                TokenKind::Dimension {
                    number: "2".into(),
                    unit: "px".into(),
                },
                TokenKind::CloseParen,
                TokenKind::Whitespace,
                TokenKind::Ident("--custom".into()),
                TokenKind::Whitespace,
                TokenKind::Ident("-webkit-test".into()),
            ]
        );
    }

    #[test]
    fn decodes_css_identifier_escapes() {
        assert_eq!(kinds(r".\31 0px { color: r\65 d; }"), vec![
            TokenKind::Delim('.'), TokenKind::Ident("10px".into()), TokenKind::Whitespace,
            TokenKind::OpenCurly, TokenKind::Whitespace, TokenKind::Ident("color".into()),
            TokenKind::Colon, TokenKind::Whitespace, TokenKind::Ident("red".into()),
            TokenKind::Semicolon, TokenKind::Whitespace, TokenKind::CloseCurly,
        ]);
    }

    #[test]
    fn invalid_newline_escape_does_not_start_identifier() {
        assert_eq!(kinds("\\\\\nname"), vec![
            TokenKind::Delim('\\'), TokenKind::Whitespace, TokenKind::Ident("name".into()),
        ]);
    }

    #[test]
    fn decodes_string_hex_escapes_and_line_continuations() {
        assert_eq!(kinds("content: \"\\4c uo\\\n Kai\";"), vec![
            TokenKind::Ident("content".into()), TokenKind::Colon, TokenKind::Whitespace,
            TokenKind::String("Luo Kai".into()), TokenKind::Semicolon,
        ]);
    }

    #[test]
    fn rejects_oversized_input() {
        let input = "a".repeat(MAX_INPUT_BYTES + 1);
        assert_eq!(
            tokenize(&input),
            Err(TokenizeError::InputTooLarge {
                size: MAX_INPUT_BYTES + 1,
                max: MAX_INPUT_BYTES,
            })
        );
    }

    #[test]
    fn rejects_excessive_token_count() {
        let input = "a ".repeat(MAX_TOKENS / 2 + 1);
        assert_eq!(
            tokenize(&input),
            Err(TokenizeError::TooManyTokens { max: MAX_TOKENS })
        );
    }
}
