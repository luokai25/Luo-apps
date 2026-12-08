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
            Self::UnterminatedString { offset } => {
                write!(f, "unterminated string at byte {offset}")
            }
            Self::NewlineInString { offset } => write!(f, "newline in string at byte {offset}"),
            Self::UnterminatedComment { offset } => {
                write!(f, "unterminated comment at byte {offset}")
            }
            Self::InputTooLarge { size, max } => {
                write!(f, "CSS input is {size} bytes; limit is {max}")
            }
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
            while i < bytes.len() && bytes[i].is_ascii_whitespace() {
                i += 1;
            }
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

        if b == b'#'
            && i + 1 < bytes.len()
            && (is_name_byte(bytes[i + 1]) || valid_escape(bytes, i + 1))
        {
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
    i + 1 < bytes.len() && bytes[i] == b'\\' && !matches!(bytes[i + 1], b'\n' | b'\r' | 0x0c)
}

fn would_start_ident(bytes: &[u8], i: usize) -> bool {
    if i >= bytes.len() {
        return false;
    }
    match bytes[i] {
        b'-' => {
            i + 1 < bytes.len()
                && (bytes[i + 1] == b'-'
                    || is_name_start_byte(bytes[i + 1])
                    || valid_escape(bytes, i + 1))
        }
        b if is_name_start_byte(b) => true,
        b'\\' => valid_escape(bytes, i),
        _ => false,
    }
}

fn would_start_number(bytes: &[u8], i: usize) -> bool {
    if i >= bytes.len() {
        return false;
    }
    match bytes[i] {
        b'+' | b'-' => {
            i + 1 < bytes.len()
                && (bytes[i + 1].is_ascii_digit()
                    || (bytes[i + 1] == b'.'
                        && i + 2 < bytes.len()
                        && bytes[i + 2].is_ascii_digit()))
        }
        b'.' => i + 1 < bytes.len() && bytes[i + 1].is_ascii_digit(),
        b'0'..=b'9' => true,
        _ => false,
    }
}

fn consume_number(input: &str, i: &mut usize) -> String {
    let bytes = input.as_bytes();
    let start = *i;
    if *i < bytes.len() && matches!(bytes[*i], b'+' | b'-') {
        *i += 1;
    }
    while *i < bytes.len() && bytes[*i].is_ascii_digit() {
        *i += 1;
    }
    if *i + 1 < bytes.len() && bytes[*i] == b'.' && bytes[*i + 1].is_ascii_digit() {
        *i += 1;
        while *i < bytes.len() && bytes[*i].is_ascii_digit() {
            *i += 1;
        }
    }
    if *i < bytes.len() && matches!(bytes[*i], b'e' | b'E') {
        let mut exp = *i + 1;
        if exp < bytes.len() && matches!(bytes[exp], b'+' | b'-') {
            exp += 1;
        }
        let digits = exp;
        while exp < bytes.len() && bytes[exp].is_ascii_digit() {
            exp += 1;
        }
        if exp > digits {
            *i = exp;
        }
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
    if *i >= bytes.len() {
        return '\u{fffd}';
    }

    if bytes[*i].is_ascii_hexdigit() {
        let mut value = 0u32;
        let mut digits = 0;
        while *i < bytes.len() && digits < 6 && bytes[*i].is_ascii_hexdigit() {
            value = value
                .saturating_mul(16)
                .saturating_add((bytes[*i] as char).to_digit(16).unwrap_or(0));
            *i += 1;
            digits += 1;
        }
        if *i < bytes.len() && bytes[*i].is_ascii_whitespace() {
            if bytes[*i] == b'\r' && *i + 1 < bytes.len() && bytes[*i + 1] == b'\n' {
                *i += 2;
            } else {
                *i += 1;
            }
        }
        return char::from_u32(value)
            .filter(|ch| *ch != '\0')
            .unwrap_or('\u{fffd}');
    }

    let ch = input[*i..].chars().next().expect("valid UTF-8 boundary");
    *i += ch.len_utf8();
    if ch == '\0' {
        '\u{fffd}'
    } else {
        ch
    }
}

const MAX_DECLARATIONS: usize = 10_000;

/// One parsed declaration from a CSS declaration list.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Declaration {
    pub property: String,
    pub value: Vec<Token>,
    pub important: bool,
    pub start: usize,
    pub end: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DeclarationError {
    Tokenize(TokenizeError),
    TooManyDeclarations { max: usize },
}

impl fmt::Display for DeclarationError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Tokenize(error) => write!(f, "CSS tokenization failed: {error}"),
            Self::TooManyDeclarations { max } => {
                write!(f, "CSS declaration limit exceeded ({max})")
            }
        }
    }
}

impl std::error::Error for DeclarationError {}

impl From<TokenizeError> for DeclarationError {
    fn from(error: TokenizeError) -> Self {
        Self::Tokenize(error)
    }
}

/// Parses a CSS declaration list. Invalid declarations are discarded and
/// parsing resumes at the next top-level semicolon. Property-specific value
/// validation and full stylesheet parsing are intentionally out of scope.
pub fn parse_declarations(input: &str) -> Result<Vec<Declaration>, DeclarationError> {
    let tokens = tokenize(input)?;
    let mut declarations = Vec::new();
    let mut segment_start = 0;
    let mut paren_depth = 0usize;
    let mut square_depth = 0usize;
    let mut curly_depth = 0usize;

    for index in 0..=tokens.len() {
        let at_end = index == tokens.len();
        let separator = !at_end
            && matches!(&tokens[index].kind, TokenKind::Semicolon)
            && paren_depth == 0
            && square_depth == 0
            && curly_depth == 0;

        if at_end || separator {
            if let Some(declaration) = parse_declaration_segment(&tokens[segment_start..index]) {
                if declarations.len() >= MAX_DECLARATIONS {
                    return Err(DeclarationError::TooManyDeclarations {
                        max: MAX_DECLARATIONS,
                    });
                }
                declarations.push(declaration);
            }
            segment_start = index + 1;
            continue;
        }

        match &tokens[index].kind {
            TokenKind::Function(_) | TokenKind::OpenParen => {
                paren_depth = paren_depth.saturating_add(1);
            }
            TokenKind::CloseParen => paren_depth = paren_depth.saturating_sub(1),
            TokenKind::OpenSquare => square_depth = square_depth.saturating_add(1),
            TokenKind::CloseSquare => square_depth = square_depth.saturating_sub(1),
            TokenKind::OpenCurly => curly_depth = curly_depth.saturating_add(1),
            TokenKind::CloseCurly => curly_depth = curly_depth.saturating_sub(1),
            _ => {}
        }
    }

    Ok(declarations)
}

fn parse_declaration_segment(segment: &[Token]) -> Option<Declaration> {
    let start_index = segment
        .iter()
        .position(|token| !is_whitespace(&token.kind))?;
    let end_index = segment
        .iter()
        .rposition(|token| !is_whitespace(&token.kind))?
        + 1;
    let meaningful = &segment[start_index..end_index];

    let property = match &meaningful.first()?.kind {
        TokenKind::Ident(name) => name.clone(),
        _ => return None,
    };

    let mut colon_index = 1;
    while colon_index < meaningful.len() && is_whitespace(&meaningful[colon_index].kind) {
        colon_index += 1;
    }
    if !matches!(&meaningful.get(colon_index)?.kind, TokenKind::Colon) {
        return None;
    }

    let mut value_start = colon_index + 1;
    while value_start < meaningful.len() && is_whitespace(&meaningful[value_start].kind) {
        value_start += 1;
    }
    let mut value_end = meaningful.len();
    while value_end > value_start && is_whitespace(&meaningful[value_end - 1].kind) {
        value_end -= 1;
    }
    if value_start == value_end {
        return None;
    }

    let mut important = false;
    if value_end > value_start
        && matches!(
            &meaningful[value_end - 1].kind,
            TokenKind::Ident(word) if word.eq_ignore_ascii_case("important")
        )
    {
        let mut bang_index = value_end - 1;
        while bang_index > value_start && is_whitespace(&meaningful[bang_index - 1].kind) {
            bang_index -= 1;
        }
        if bang_index > value_start
            && matches!(&meaningful[bang_index - 1].kind, TokenKind::Delim('!'))
        {
            important = true;
            value_end = bang_index - 1;
            while value_end > value_start && is_whitespace(&meaningful[value_end - 1].kind) {
                value_end -= 1;
            }
            if value_start == value_end {
                return None;
            }
        }
    }

    let value = meaningful[value_start..value_end].to_vec();
    let first = meaningful.first()?;
    let last = meaningful.last()?;
    Some(Declaration {
        property,
        value,
        important,
        start: first.start,
        end: last.end,
    })
}

fn is_whitespace(kind: &TokenKind) -> bool {
    matches!(kind, TokenKind::Whitespace)
}

const MAX_SELECTOR_GROUPS: usize = 256;
const MAX_SELECTOR_COMPOUNDS: usize = 256;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SelectorList {
    pub selectors: Vec<ComplexSelector>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ComplexSelector {
    pub compounds: Vec<CompoundSelector>,
    /// Each combinator joins compounds[i] to compounds[i + 1].
    pub combinators: Vec<Combinator>,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct CompoundSelector {
    pub type_name: Option<String>,
    pub universal: bool,
    pub simples: Vec<SimpleSelector>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SimpleSelector {
    Id(String),
    Class(String),
    AttributeExists(String),
    AttributeEquals(String, String),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Combinator {
    Descendant,
    Child,
    AdjacentSibling,
    GeneralSibling,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SelectorError {
    Tokenize(TokenizeError),
    InvalidSelector { offset: usize },
    TooManySelectorGroups { max: usize },
    TooManySelectorCompounds { max: usize },
}

impl fmt::Display for SelectorError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Tokenize(error) => write!(f, "selector tokenization failed: {error}"),
            Self::InvalidSelector { offset } => write!(f, "invalid selector near byte {offset}"),
            Self::TooManySelectorGroups { max } => {
                write!(f, "selector group limit exceeded ({max})")
            }
            Self::TooManySelectorCompounds { max } => {
                write!(f, "selector compound limit exceeded ({max})")
            }
        }
    }
}

impl std::error::Error for SelectorError {}

impl From<TokenizeError> for SelectorError {
    fn from(error: TokenizeError) -> Self {
        Self::Tokenize(error)
    }
}

/// Parses a useful selector subset: type, universal, ID, class, attribute
/// existence/equality, selector lists, and descendant/child/sibling combinators.
/// Pseudo-classes, pseudo-elements, namespaces, and attribute flags are not
/// implemented yet.
pub fn parse_selector_list(input: &str) -> Result<SelectorList, SelectorError> {
    let tokens = tokenize(input)?;
    let mut groups: Vec<Vec<Token>> = Vec::new();
    let mut current = Vec::new();
    for token in tokens {
        if matches!(token.kind, TokenKind::Comma) {
            if current.is_empty() {
                return Err(SelectorError::InvalidSelector {
                    offset: token.start,
                });
            }
            groups.push(std::mem::take(&mut current));
        } else {
            current.push(token);
        }
    }
    if current.is_empty() {
        if groups.is_empty() {
            return Err(SelectorError::InvalidSelector { offset: 0 });
        }
        return Err(SelectorError::InvalidSelector {
            offset: input.len(),
        });
    }
    groups.push(current);
    if groups.len() > MAX_SELECTOR_GROUPS {
        return Err(SelectorError::TooManySelectorGroups {
            max: MAX_SELECTOR_GROUPS,
        });
    }

    let mut selectors = Vec::with_capacity(groups.len());
    for group in groups {
        selectors.push(parse_complex_selector(&group)?);
    }
    Ok(SelectorList { selectors })
}

fn parse_complex_selector(tokens: &[Token]) -> Result<ComplexSelector, SelectorError> {
    let mut cursor = 0;
    skip_selector_whitespace(tokens, &mut cursor);
    let mut compounds = vec![parse_compound_selector(tokens, &mut cursor)?];
    let mut combinators = Vec::new();

    loop {
        let had_whitespace = skip_selector_whitespace(tokens, &mut cursor);
        if cursor == tokens.len() {
            break;
        }

        let combinator = match &tokens[cursor].kind {
            TokenKind::Delim('>') => {
                cursor += 1;
                skip_selector_whitespace(tokens, &mut cursor);
                Combinator::Child
            }
            TokenKind::Delim('+') => {
                cursor += 1;
                skip_selector_whitespace(tokens, &mut cursor);
                Combinator::AdjacentSibling
            }
            TokenKind::Delim('~') => {
                cursor += 1;
                skip_selector_whitespace(tokens, &mut cursor);
                Combinator::GeneralSibling
            }
            _ if had_whitespace => Combinator::Descendant,
            _ => return Err(selector_error_at(tokens, cursor)),
        };

        if cursor >= tokens.len() {
            return Err(selector_error_at(tokens, cursor.saturating_sub(1)));
        }
        combinators.push(combinator);
        compounds.push(parse_compound_selector(tokens, &mut cursor)?);
        if compounds.len() > MAX_SELECTOR_COMPOUNDS {
            return Err(SelectorError::TooManySelectorCompounds {
                max: MAX_SELECTOR_COMPOUNDS,
            });
        }
    }

    if compounds.len() != combinators.len() + 1 {
        return Err(selector_error_at(tokens, cursor.saturating_sub(1)));
    }
    Ok(ComplexSelector {
        compounds,
        combinators,
    })
}

fn parse_compound_selector(
    tokens: &[Token],
    cursor: &mut usize,
) -> Result<CompoundSelector, SelectorError> {
    let mut compound = CompoundSelector::default();
    if *cursor >= tokens.len() {
        return Err(selector_error_at(tokens, cursor.saturating_sub(1)));
    }

    match &tokens[*cursor].kind {
        TokenKind::Ident(name) => {
            compound.type_name = Some(name.to_ascii_lowercase());
            *cursor += 1;
        }
        TokenKind::Delim('*') => {
            compound.universal = true;
            *cursor += 1;
        }
        _ => {}
    }

    loop {
        if *cursor >= tokens.len() {
            break;
        }
        match &tokens[*cursor].kind {
            TokenKind::Hash(value) => {
                compound.simples.push(SimpleSelector::Id(value.clone()));
                *cursor += 1;
            }
            TokenKind::Delim('.') => {
                let offset = tokens[*cursor].start;
                *cursor += 1;
                match tokens.get(*cursor).map(|token| &token.kind) {
                    Some(TokenKind::Ident(value)) => {
                        compound.simples.push(SimpleSelector::Class(value.clone()));
                        *cursor += 1;
                    }
                    _ => return Err(SelectorError::InvalidSelector { offset }),
                }
            }
            TokenKind::OpenSquare => {
                let offset = tokens[*cursor].start;
                *cursor += 1;
                skip_selector_whitespace(tokens, cursor);
                let name = match tokens.get(*cursor).map(|token| &token.kind) {
                    Some(TokenKind::Ident(value)) => value.clone(),
                    _ => return Err(SelectorError::InvalidSelector { offset }),
                };
                *cursor += 1;
                skip_selector_whitespace(tokens, cursor);
                if matches!(
                    tokens.get(*cursor).map(|token| &token.kind),
                    Some(TokenKind::CloseSquare)
                ) {
                    *cursor += 1;
                    compound.simples.push(SimpleSelector::AttributeExists(name));
                    continue;
                }
                if !matches!(
                    tokens.get(*cursor).map(|token| &token.kind),
                    Some(TokenKind::Delim('='))
                ) {
                    return Err(SelectorError::InvalidSelector { offset });
                }
                *cursor += 1;
                skip_selector_whitespace(tokens, cursor);
                let value = match tokens.get(*cursor).map(|token| &token.kind) {
                    Some(TokenKind::Ident(value)) | Some(TokenKind::String(value)) => value.clone(),
                    _ => return Err(SelectorError::InvalidSelector { offset }),
                };
                *cursor += 1;
                skip_selector_whitespace(tokens, cursor);
                if !matches!(
                    tokens.get(*cursor).map(|token| &token.kind),
                    Some(TokenKind::CloseSquare)
                ) {
                    return Err(SelectorError::InvalidSelector { offset });
                }
                *cursor += 1;
                compound
                    .simples
                    .push(SimpleSelector::AttributeEquals(name, value));
            }
            _ => break,
        }
    }

    if compound.type_name.is_none() && !compound.universal && compound.simples.is_empty() {
        return Err(selector_error_at(tokens, *cursor));
    }
    Ok(compound)
}

fn skip_selector_whitespace(tokens: &[Token], cursor: &mut usize) -> bool {
    let start = *cursor;
    while *cursor < tokens.len() && is_whitespace(&tokens[*cursor].kind) {
        *cursor += 1;
    }
    *cursor > start
}

fn selector_error_at(tokens: &[Token], index: usize) -> SelectorError {
    SelectorError::InvalidSelector {
        offset: tokens.get(index).map_or(0, |token| token.start),
    }
}

/// Matches an element. Ancestors are ordered outermost-to-parent; previous
/// siblings are ordered first-to-immediately-previous.
/// Context for matching one element. Ancestors are ordered outermost-to-parent.
/// Each ancestor's previous-sibling slice is aligned by index in ancestor_previous_siblings.
pub struct SelectorMatchContext<'a> {
    pub ancestors: &'a [&'a luo_dom::Node],
    pub previous_siblings: &'a [&'a luo_dom::Node],
    pub ancestor_previous_siblings: &'a [&'a [&'a luo_dom::Node]],
}

/// Convenience matcher. For sibling combinators on ancestors, use the
/// contextual API and supply the ancestor sibling paths.
pub fn matches_selector(
    selector: &ComplexSelector,
    element: &luo_dom::Node,
    ancestors: &[&luo_dom::Node],
    previous_siblings: &[&luo_dom::Node],
) -> bool {
    matches_selector_with_context(
        selector,
        element,
        &SelectorMatchContext {
            ancestors,
            previous_siblings,
            ancestor_previous_siblings: &[],
        },
    )
}

pub fn matches_selector_with_context(
    selector: &ComplexSelector,
    element: &luo_dom::Node,
    context: &SelectorMatchContext<'_>,
) -> bool {
    if selector.compounds.is_empty() {
        return false;
    }
    matches_selector_at(
        selector,
        selector.compounds.len() - 1,
        element,
        context.ancestors,
        context.ancestor_previous_siblings,
        context.previous_siblings,
    )
}

fn matches_selector_at(
    selector: &ComplexSelector,
    index: usize,
    element: &luo_dom::Node,
    ancestors: &[&luo_dom::Node],
    ancestor_previous_siblings: &[&[&luo_dom::Node]],
    previous_siblings: &[&luo_dom::Node],
) -> bool {
    if !matches_compound_selector(&selector.compounds[index], element) {
        return false;
    }
    if index == 0 {
        return true;
    }

    match selector.combinators[index - 1] {
        Combinator::Child => {
            let Some(parent_index) = ancestors.len().checked_sub(1) else {
                return false;
            };
            matches_selector_at(
                selector,
                index - 1,
                ancestors[parent_index],
                &ancestors[..parent_index],
                &ancestor_previous_siblings[..ancestor_previous_siblings.len().min(parent_index)],
                ancestor_previous_siblings
                    .get(parent_index)
                    .copied()
                    .unwrap_or(&[]),
            )
        }
        Combinator::Descendant => ancestors.iter().enumerate().rev().any(|(i, ancestor)| {
            matches_selector_at(
                selector,
                index - 1,
                ancestor,
                &ancestors[..i],
                &ancestor_previous_siblings[..ancestor_previous_siblings.len().min(i)],
                ancestor_previous_siblings.get(i).copied().unwrap_or(&[]),
            )
        }),
        Combinator::AdjacentSibling => {
            let Some(previous_index) = previous_siblings.len().checked_sub(1) else {
                return false;
            };
            matches_selector_at(
                selector,
                index - 1,
                previous_siblings[previous_index],
                ancestors,
                ancestor_previous_siblings,
                &previous_siblings[..previous_index],
            )
        }
        Combinator::GeneralSibling => {
            previous_siblings
                .iter()
                .enumerate()
                .rev()
                .any(|(i, sibling)| {
                    matches_selector_at(
                        selector,
                        index - 1,
                        sibling,
                        ancestors,
                        ancestor_previous_siblings,
                        &previous_siblings[..i],
                    )
                })
        }
    }
}

fn matches_compound_selector(compound: &CompoundSelector, node: &luo_dom::Node) -> bool {
    let (tag, attributes) = match node {
        luo_dom::Node::Element {
            tag, attributes, ..
        } => (tag, attributes),
        luo_dom::Node::Document { .. } | luo_dom::Node::Text(_) => return false,
    };
    if compound
        .type_name
        .as_ref()
        .is_some_and(|name| !tag.eq_ignore_ascii_case(name))
    {
        return false;
    }
    compound.simples.iter().all(|simple| match simple {
        SimpleSelector::Id(value) => attributes
            .iter()
            .any(|(name, actual)| name.eq_ignore_ascii_case("id") && actual == value),
        SimpleSelector::Class(value) => attributes.iter().any(|(name, actual)| {
            name.eq_ignore_ascii_case("class")
                && actual.split_ascii_whitespace().any(|class| class == value)
        }),
        SimpleSelector::AttributeExists(name) => attributes
            .iter()
            .any(|(actual, _)| actual.eq_ignore_ascii_case(name)),
        SimpleSelector::AttributeEquals(name, value) => {
            attributes.iter().any(|(actual, actual_value)| {
                actual.eq_ignore_ascii_case(name) && actual_value == value
            })
        }
    })
}

use std::collections::BTreeMap;

/// CSS selector specificity, ordered lexicographically.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Default)]
pub struct Specificity {
    pub inline: u32,
    pub ids: u32,
    pub classes: u32,
    pub types: u32,
}

pub fn selector_specificity(selector: &ComplexSelector) -> Specificity {
    let mut specificity = Specificity::default();
    for compound in &selector.compounds {
        if compound.type_name.is_some() {
            specificity.types = specificity.types.saturating_add(1);
        }
        for simple in &compound.simples {
            match simple {
                SimpleSelector::Id(_) => specificity.ids = specificity.ids.saturating_add(1),
                SimpleSelector::Class(_)
                | SimpleSelector::AttributeExists(_)
                | SimpleSelector::AttributeEquals(_, _) => {
                    specificity.classes = specificity.classes.saturating_add(1);
                }
            }
        }
    }
    specificity
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StyleRule {
    pub selectors: SelectorList,
    pub declarations: Vec<Declaration>,
    pub source_order: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CascadedValue {
    pub value: Vec<Token>,
    pub important: bool,
    pub specificity: Specificity,
    pub source_order: u64,
    pub declaration_order: usize,
}

#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct CascadedStyle {
    pub properties: BTreeMap<String, CascadedValue>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
struct CascadePriority {
    important: bool,
    specificity: Specificity,
    source_order: u64,
    declaration_order: usize,
}

impl CascadedStyle {
    pub fn get(&self, property: &str) -> Option<&CascadedValue> {
        let key = if property.starts_with("--") {
            property.to_string()
        } else {
            property.to_ascii_lowercase()
        };
        self.properties.get(&key)
    }
}

/// A computed style paired with its source DOM node and child style nodes.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StyledNode<'a> {
    pub node: &'a luo_dom::Node,
    pub style: ComputedStyle,
    pub children: Vec<StyledNode<'a>>,
}

/// Computes the author cascade and inherited style for every node in a DOM tree.
///
/// Selector matching receives full ancestor and previous-sibling context.
/// Invalid or oversized inline style attributes are ignored as invalid CSS.
pub fn compute_document_styles<'a>(root: &'a luo_dom::Node, rules: &[StyleRule]) -> StyledNode<'a> {
    fn build<'a>(
        node: &'a luo_dom::Node,
        parent_style: Option<&ComputedStyle>,
        ancestors: &mut Vec<&'a luo_dom::Node>,
        ancestor_previous_siblings: &mut Vec<Vec<&'a luo_dom::Node>>,
        previous_siblings: &[&'a luo_dom::Node],
        rules: &[StyleRule],
    ) -> StyledNode<'a> {
        let ancestor_sibling_slices: Vec<&[&'a luo_dom::Node]> = ancestor_previous_siblings
            .iter()
            .map(Vec::as_slice)
            .collect();
        let context = SelectorMatchContext {
            ancestors,
            previous_siblings,
            ancestor_previous_siblings: &ancestor_sibling_slices,
        };

        let inline_declarations = match node {
            luo_dom::Node::Element { attributes, .. } => attributes
                .iter()
                .find(|(name, _)| name.eq_ignore_ascii_case("style"))
                .and_then(|(_, value)| parse_declarations(value).ok())
                .unwrap_or_default(),
            luo_dom::Node::Document { .. } | luo_dom::Node::Text(_) => Vec::new(),
        };
        let cascaded = match node {
            luo_dom::Node::Element { .. } => {
                cascade_for_element(node, &context, rules, &inline_declarations)
            }
            luo_dom::Node::Document { .. } | luo_dom::Node::Text(_) => CascadedStyle::default(),
        };
        let style = compute_style(&cascaded, parent_style);

        let source_children = node.children();
        let siblings: Vec<&'a luo_dom::Node> = source_children.iter().collect();
        ancestors.push(node);
        let mut children = Vec::with_capacity(source_children.len());
        for (index, child) in source_children.iter().enumerate() {
            ancestor_previous_siblings.push(previous_siblings.to_vec());
            children.push(build(
                child,
                Some(&style),
                ancestors,
                ancestor_previous_siblings,
                &siblings[..index],
                rules,
            ));
            ancestor_previous_siblings.pop();
        }
        ancestors.pop();

        StyledNode {
            node,
            style,
            children,
        }
    }

    build(root, None, &mut Vec::new(), &mut Vec::new(), &[], rules)
}

/// Applies author rules to one element. This is a cascade stage, not computed
/// style: inheritance, initial values, origin layers, animations, and property
/// validation are intentionally not applied yet. Inline declarations are
/// treated as author inline style with higher specificity than selector rules.
pub fn cascade_for_element(
    element: &luo_dom::Node,
    context: &SelectorMatchContext<'_>,
    rules: &[StyleRule],
    inline_declarations: &[Declaration],
) -> CascadedStyle {
    let mut winners: BTreeMap<String, (CascadePriority, CascadedValue)> = BTreeMap::new();

    for rule in rules {
        let matched_specificity = rule
            .selectors
            .selectors
            .iter()
            .filter(|selector| matches_selector_with_context(selector, element, context))
            .map(selector_specificity)
            .max();

        let Some(specificity) = matched_specificity else {
            continue;
        };
        apply_declarations(
            &mut winners,
            &rule.declarations,
            specificity,
            rule.source_order,
        );
    }

    let inline_specificity = Specificity {
        inline: 1,
        ..Specificity::default()
    };
    apply_declarations(
        &mut winners,
        inline_declarations,
        inline_specificity,
        u64::MAX,
    );

    CascadedStyle {
        properties: winners
            .into_iter()
            .map(|(name, (_, value))| (name, value))
            .collect(),
    }
}

fn apply_declarations(
    winners: &mut BTreeMap<String, (CascadePriority, CascadedValue)>,
    declarations: &[Declaration],
    specificity: Specificity,
    source_order: u64,
) {
    for (declaration_order, declaration) in declarations.iter().enumerate() {
        let property = if declaration.property.starts_with("--") {
            declaration.property.clone()
        } else {
            declaration.property.to_ascii_lowercase()
        };
        let priority = CascadePriority {
            important: declaration.important,
            specificity,
            source_order,
            declaration_order,
        };
        let value = CascadedValue {
            value: declaration.value.clone(),
            important: declaration.important,
            specificity,
            source_order,
            declaration_order,
        };

        let should_replace = winners
            .get(&property)
            .is_none_or(|(current_priority, _)| priority >= *current_priority);
        if should_replace {
            winners.insert(property, (priority, value));
        }
    }
}

/// Computed values retain tokens until property-specific computation exists.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ComputedStyle {
    pub properties: BTreeMap<String, Vec<Token>>,
}

impl ComputedStyle {
    pub fn get(&self, property: &str) -> Option<&[Token]> {
        let key = if property.starts_with("--") {
            property.to_string()
        } else {
            property.to_ascii_lowercase()
        };
        self.properties.get(&key).map(Vec::as_slice)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum CssWideKeyword {
    Inherit,
    Initial,
    Unset,
    Revert,
}

fn css_wide_keyword(tokens: &[Token]) -> Option<CssWideKeyword> {
    let meaningful: Vec<&Token> = tokens.iter().filter(|t| !is_whitespace(&t.kind)).collect();
    if meaningful.len() != 1 {
        return None;
    }
    match &meaningful[0].kind {
        TokenKind::Ident(v) if v.eq_ignore_ascii_case("inherit") => Some(CssWideKeyword::Inherit),
        TokenKind::Ident(v) if v.eq_ignore_ascii_case("initial") => Some(CssWideKeyword::Initial),
        TokenKind::Ident(v) if v.eq_ignore_ascii_case("unset") => Some(CssWideKeyword::Unset),
        TokenKind::Ident(v) if v.eq_ignore_ascii_case("revert") => Some(CssWideKeyword::Revert),
        _ => None,
    }
}

fn is_inherited_property(p: &str) -> bool {
    matches!(
        p,
        "color"
            | "cursor"
            | "direction"
            | "font"
            | "font-family"
            | "font-size"
            | "font-style"
            | "font-variant"
            | "font-weight"
            | "letter-spacing"
            | "line-height"
            | "list-style"
            | "list-style-image"
            | "list-style-position"
            | "list-style-type"
            | "text-align"
            | "text-indent"
            | "text-transform"
            | "visibility"
            | "white-space"
            | "word-spacing"
    )
}

fn initial_value(p: &str) -> Option<Vec<Token>> {
    let value = match p {
        "color" => "canvastext",
        "display" => "inline",
        "visibility" => "visible",
        "opacity" => "1",
        "position" => "static",
        "overflow" => "visible",
        "font-style" | "font-weight" | "line-height" | "white-space" => "normal",
        "font-size" => "medium",
        "font-family" => "serif",
        "text-align" => "start",
        "direction" => "ltr",
        "cursor" => "auto",
        "letter-spacing" | "word-spacing" => "normal",
        "text-transform" => "none",
        "text-indent" => "0",
        "list-style-type" => "disc",
        "list-style-position" => "outside",
        "list-style-image" => "none",
        "background-color" => "transparent",
        "border-style" => "none",
        "margin" | "padding" | "top" | "right" | "bottom" | "left" => "0",
        "width" | "height" | "min-width" | "min-height" => "auto",
        "max-width" | "max-height" => "none",
        "z-index" => "auto",
        "float" | "clear" => "none",
        _ => return None,
    };
    tokenize(value).ok()
}

/// Resolves inheritance and a deliberately small initial-value registry.
/// Parent style is explicit because the current DOM has no parent pointers.
/// The revert keyword is preserved until cascade origins/layers are modeled.
pub fn compute_style(cascaded: &CascadedStyle, parent: Option<&ComputedStyle>) -> ComputedStyle {
    let mut properties = BTreeMap::new();
    for p in [
        "color",
        "cursor",
        "direction",
        "font",
        "font-family",
        "font-size",
        "font-style",
        "font-variant",
        "font-weight",
        "letter-spacing",
        "line-height",
        "list-style",
        "list-style-image",
        "list-style-position",
        "list-style-type",
        "text-align",
        "text-indent",
        "text-transform",
        "visibility",
        "white-space",
        "word-spacing",
        "display",
        "opacity",
        "position",
        "overflow",
        "background-color",
        "border-style",
        "margin",
        "padding",
        "top",
        "right",
        "bottom",
        "left",
        "width",
        "height",
        "min-width",
        "min-height",
        "max-width",
        "max-height",
        "z-index",
        "float",
        "clear",
    ] {
        let inherited = if is_inherited_property(p) {
            parent.and_then(|s| s.get(p)).map(|v| v.to_vec())
        } else {
            None
        };
        if let Some(v) = inherited.or_else(|| initial_value(p)) {
            properties.insert(p.to_string(), v);
        }
    }
    if let Some(parent) = parent {
        for (name, value) in &parent.properties {
            if name.starts_with("--") {
                properties
                    .entry(name.clone())
                    .or_insert_with(|| value.clone());
            }
        }
    }
    for (p, declaration) in &cascaded.properties {
        let inherits = p.starts_with("--") || is_inherited_property(p);
        let value = match css_wide_keyword(&declaration.value) {
            Some(CssWideKeyword::Inherit) => parent
                .and_then(|s| s.get(p))
                .map(|v| v.to_vec())
                .or_else(|| {
                    if p.starts_with("--") {
                        Some(Vec::new())
                    } else {
                        initial_value(p)
                    }
                }),
            Some(CssWideKeyword::Initial) => {
                if p.starts_with("--") {
                    Some(Vec::new())
                } else {
                    initial_value(p)
                }
            }
            Some(CssWideKeyword::Unset) => {
                if inherits {
                    parent
                        .and_then(|s| s.get(p))
                        .map(|v| v.to_vec())
                        .or_else(|| {
                            if p.starts_with("--") {
                                Some(Vec::new())
                            } else {
                                initial_value(p)
                            }
                        })
                } else if p.starts_with("--") {
                    Some(Vec::new())
                } else {
                    initial_value(p)
                }
            }
            Some(CssWideKeyword::Revert) | None => Some(declaration.value.clone()),
        };
        if let Some(v) = value {
            properties.insert(p.clone(), v);
        } else {
            properties.remove(p);
        }
    }
    ComputedStyle { properties }
}

const MAX_VAR_EXPANSION_DEPTH: usize = 64;

/// Failure to substitute a CSS custom property reference.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum VariableResolutionError {
    InvalidVarFunction,
    MissingCustomProperty(String),
    CyclicReference(String),
    ExpansionDepthExceeded,
    ExpansionTokenLimitExceeded,
}

/// Resolves var() references using the custom properties stored in a computed
/// style. Fallback arguments are used for missing or cyclic references.
/// Expansion is bounded to protect the engine from adversarial CSS input.
pub fn resolve_custom_properties(
    style: &ComputedStyle,
    tokens: &[Token],
) -> Result<Vec<Token>, VariableResolutionError> {
    let mut output = Vec::new();
    let mut stack = Vec::new();
    substitute_var_tokens(tokens, style, &mut stack, 0, &mut output)?;
    Ok(output)
}

fn substitute_var_tokens(
    tokens: &[Token],
    style: &ComputedStyle,
    stack: &mut Vec<String>,
    depth: usize,
    output: &mut Vec<Token>,
) -> Result<(), VariableResolutionError> {
    if depth > MAX_VAR_EXPANSION_DEPTH {
        return Err(VariableResolutionError::ExpansionDepthExceeded);
    }

    let mut index = 0usize;
    while index < tokens.len() {
        let is_var = matches!(
            &tokens[index].kind,
            TokenKind::Function(name) if name.eq_ignore_ascii_case("var")
        );
        if !is_var {
            output.push(tokens[index].clone());
            if output.len() > MAX_TOKENS {
                return Err(VariableResolutionError::ExpansionTokenLimitExceeded);
            }
            index += 1;
            continue;
        }

        let open_index = index;
        let mut nesting = 1usize;
        let mut close_index = None;
        let mut comma_index = None;
        let mut scan = index + 1;
        while scan < tokens.len() {
            match &tokens[scan].kind {
                TokenKind::Function(_) | TokenKind::OpenParen => {
                    nesting = nesting.saturating_add(1)
                }
                TokenKind::CloseParen => {
                    nesting = nesting.saturating_sub(1);
                    if nesting == 0 {
                        close_index = Some(scan);
                        break;
                    }
                }
                TokenKind::Comma if nesting == 1 && comma_index.is_none() => {
                    comma_index = Some(scan)
                }
                _ => {}
            }
            scan += 1;
        }
        let Some(close) = close_index else {
            return Err(VariableResolutionError::InvalidVarFunction);
        };

        let argument_end = comma_index.unwrap_or(close);
        let argument = &tokens[open_index + 1..argument_end];
        let meaningful: Vec<&Token> = argument
            .iter()
            .filter(|token| !is_whitespace(&token.kind))
            .collect();
        let property = match meaningful.as_slice() {
            [Token {
                kind: TokenKind::Ident(name),
                ..
            }] if name.starts_with("--") && name.len() > 2 => name.clone(),
            _ => return Err(VariableResolutionError::InvalidVarFunction),
        };

        let mut resolved = Vec::new();
        let custom_value = style.properties.get(&property);
        let reference_result = if stack.iter().any(|active| active == &property) {
            Err(VariableResolutionError::CyclicReference(property.clone()))
        } else if let Some(value) = custom_value {
            stack.push(property.clone());
            let result = substitute_var_tokens(value, style, stack, depth + 1, &mut resolved);
            stack.pop();
            result
        } else {
            Err(VariableResolutionError::MissingCustomProperty(
                property.clone(),
            ))
        };

        match reference_result {
            Ok(()) => output.extend(resolved),
            Err(error) => {
                if let Some(comma) = comma_index {
                    substitute_var_tokens(
                        &tokens[comma + 1..close],
                        style,
                        stack,
                        depth + 1,
                        output,
                    )?;
                } else {
                    return Err(error);
                }
            }
        }

        if output.len() > MAX_TOKENS {
            return Err(VariableResolutionError::ExpansionTokenLimitExceeded);
        }
        index = close + 1;
    }
    Ok(())
}

/// Inputs needed for early CSS absolute-length conversion.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LengthContext {
    pub font_size_px: f64,
    pub root_font_size_px: f64,
    pub viewport_width_px: f64,
    pub viewport_height_px: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub enum LengthResolution {
    Pixels(f64),
    Percentage(f64),
    UnsupportedUnit(String),
    NotLength,
    InvalidNumber,
}

/// Converts a single CSS numeric token. Percentages remain percentages because
/// their basis depends on the property and containing block.
pub fn resolve_length(tokens: &[Token], context: LengthContext) -> LengthResolution {
    let meaningful: Vec<&Token> = tokens.iter().filter(|t| !is_whitespace(&t.kind)).collect();
    if meaningful.len() != 1 {
        return LengthResolution::NotLength;
    }
    let (number, unit) = match &meaningful[0].kind {
        TokenKind::Number(value) if value.parse::<f64>().ok() == Some(0.0) => (value, ""),
        TokenKind::Dimension { number, unit } => (number, unit.as_str()),
        TokenKind::Percentage(value) => {
            return match value.parse::<f64>() {
                Ok(n) if n.is_finite() => LengthResolution::Percentage(n),
                _ => LengthResolution::InvalidNumber,
            };
        }
        _ => return LengthResolution::NotLength,
    };
    let Ok(value) = number.parse::<f64>() else {
        return LengthResolution::InvalidNumber;
    };
    if !value.is_finite() {
        return LengthResolution::InvalidNumber;
    }
    let factor = match unit.to_ascii_lowercase().as_str() {
        "" | "px" => 1.0,
        "em" => context.font_size_px,
        "rem" => context.root_font_size_px,
        "vw" => context.viewport_width_px / 100.0,
        "vh" => context.viewport_height_px / 100.0,
        _ => return LengthResolution::UnsupportedUnit(unit.to_string()),
    };
    if !factor.is_finite() || factor < 0.0 {
        return LengthResolution::InvalidNumber;
    }
    let pixels = value * factor;
    if pixels.is_finite() {
        LengthResolution::Pixels(pixels)
    } else {
        LengthResolution::InvalidNumber
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StyleSheetError {
    Tokenize(TokenizeError),
    Selector(SelectorError),
    Declaration(DeclarationError),
    UnexpectedClosingBrace { offset: usize },
    UnterminatedBlock { offset: usize },
    InvalidAtRule { offset: usize },
}

impl fmt::Display for StyleSheetError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Tokenize(error) => write!(f, "stylesheet tokenization failed: {error}"),
            Self::Selector(error) => write!(f, "invalid style rule selector: {error}"),
            Self::Declaration(error) => write!(f, "invalid style rule declarations: {error}"),
            Self::UnexpectedClosingBrace { offset } => {
                write!(f, "unexpected closing brace at byte {offset}")
            }
            Self::UnterminatedBlock { offset } => {
                write!(f, "unterminated style rule block at byte {offset}")
            }
            Self::InvalidAtRule { offset } => write!(f, "invalid at-rule at byte {offset}"),
        }
    }
}

impl std::error::Error for StyleSheetError {}

impl From<TokenizeError> for StyleSheetError {
    fn from(error: TokenizeError) -> Self {
        Self::Tokenize(error)
    }
}

impl From<SelectorError> for StyleSheetError {
    fn from(error: SelectorError) -> Self {
        Self::Selector(error)
    }
}

impl From<DeclarationError> for StyleSheetError {
    fn from(error: DeclarationError) -> Self {
        Self::Declaration(error)
    }
}

/// Parses top-level qualified style rules. At-rules are safely skipped as
/// whole blocks or semicolon statements; their nested rules are not evaluated.
/// This is an early stylesheet subset, not a complete CSS parser.
pub fn parse_stylesheet(input: &str) -> Result<Vec<StyleRule>, StyleSheetError> {
    let tokens = tokenize(input)?;
    let mut cursor = 0usize;
    let mut source_order = 0u64;
    let mut rules = Vec::new();

    while cursor < tokens.len() {
        while cursor < tokens.len() && is_whitespace(&tokens[cursor].kind) {
            cursor += 1;
        }
        if cursor >= tokens.len() {
            break;
        }
        if matches!(tokens[cursor].kind, TokenKind::CloseCurly) {
            return Err(StyleSheetError::UnexpectedClosingBrace {
                offset: tokens[cursor].start,
            });
        }

        let prelude_start = cursor;
        let mut scan = cursor;
        let mut paren_depth = 0usize;
        let mut square_depth = 0usize;
        let mut block_open = None;
        let mut statement_end = None;

        while scan < tokens.len() {
            match &tokens[scan].kind {
                TokenKind::Function(_) | TokenKind::OpenParen => {
                    paren_depth = paren_depth.saturating_add(1)
                }
                TokenKind::CloseParen => paren_depth = paren_depth.saturating_sub(1),
                TokenKind::OpenSquare => square_depth = square_depth.saturating_add(1),
                TokenKind::CloseSquare => square_depth = square_depth.saturating_sub(1),
                TokenKind::OpenCurly if paren_depth == 0 && square_depth == 0 => {
                    block_open = Some(scan);
                    break;
                }
                TokenKind::Semicolon if paren_depth == 0 && square_depth == 0 => {
                    statement_end = Some(scan);
                    break;
                }
                TokenKind::CloseCurly if paren_depth == 0 && square_depth == 0 => {
                    return Err(StyleSheetError::UnexpectedClosingBrace {
                        offset: tokens[scan].start,
                    });
                }
                _ => {}
            }
            scan += 1;
        }

        if let Some(end) = statement_end {
            let is_at_rule = tokens[prelude_start..end]
                .iter()
                .find(|token| !is_whitespace(&token.kind))
                .is_some_and(|token| matches!(token.kind, TokenKind::AtKeyword(_)));
            if !is_at_rule {
                return Err(StyleSheetError::InvalidAtRule {
                    offset: tokens[prelude_start].start,
                });
            }
            cursor = end + 1;
            continue;
        }

        let Some(open_index) = block_open else {
            return Err(StyleSheetError::UnterminatedBlock {
                offset: tokens[prelude_start].start,
            });
        };

        let is_at_rule = tokens[prelude_start..open_index]
            .iter()
            .find(|token| !is_whitespace(&token.kind))
            .is_some_and(|token| matches!(token.kind, TokenKind::AtKeyword(_)));

        let mut depth = 1usize;
        let mut close_index = None;
        let mut scan_block = open_index + 1;
        while scan_block < tokens.len() {
            match tokens[scan_block].kind {
                TokenKind::OpenCurly => depth = depth.saturating_add(1),
                TokenKind::CloseCurly => {
                    depth = depth.saturating_sub(1);
                    if depth == 0 {
                        close_index = Some(scan_block);
                        break;
                    }
                }
                _ => {}
            }
            scan_block += 1;
        }

        let Some(close_index) = close_index else {
            return Err(StyleSheetError::UnterminatedBlock {
                offset: tokens[open_index].start,
            });
        };

        if !is_at_rule {
            let selector_start = tokens[prelude_start].start;
            let selector_end = tokens[open_index].start;
            let body_start = tokens[open_index].end;
            let body_end = tokens[close_index].start;
            let selectors = parse_selector_list(&input[selector_start..selector_end])?;
            let declarations = parse_declarations(&input[body_start..body_end])?;
            rules.push(StyleRule {
                selectors,
                declarations,
                source_order,
            });
            source_order = source_order.saturating_add(1);
        }

        cursor = close_index + 1;
    }

    Ok(rules)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(input: &str) -> Vec<TokenKind> {
        tokenize(input)
            .unwrap()
            .into_iter()
            .map(|token| token.kind)
            .collect()
    }

    fn element(tag: &str, attributes: &[(&str, &str)]) -> luo_dom::Node {
        luo_dom::Node::Element {
            tag: tag.into(),
            attributes: attributes
                .iter()
                .map(|(name, value)| ((*name).into(), (*value).into()))
                .collect(),
            children: Vec::new(),
        }
    }

    #[test]
    fn parses_selector_lists_and_compounds() {
        let parsed = parse_selector_list("main#app.shell, p.note[data-kind=lead]").unwrap();
        assert_eq!(parsed.selectors.len(), 2);
        assert_eq!(
            parsed.selectors[0].compounds[0].type_name.as_deref(),
            Some("main")
        );
        assert_eq!(parsed.selectors[0].compounds[0].simples.len(), 2);
        assert_eq!(parsed.selectors[1].compounds[0].simples.len(), 2);
    }

    #[test]
    fn supports_universal_selectors() {
        let node = element("article", &[("class", "card")]);
        let universal = parse_selector_list("*").unwrap();
        let universal_class = parse_selector_list("*.card").unwrap();
        assert!(matches_selector(&universal.selectors[0], &node, &[], &[]));
        assert!(matches_selector(
            &universal_class.selectors[0],
            &node,
            &[],
            &[]
        ));
    }

    #[test]
    fn matches_sibling_combinator_chains_with_ancestor_context() {
        let earlier = element("header", &[]);
        let heading = element("h2", &[]);
        let paragraph = element("p", &[]);
        let wrapper = element("main", &[]);
        let ancestors = [&wrapper];
        let ancestor_siblings: [&[&luo_dom::Node]; 1] = [&[]];
        let siblings = [&earlier, &heading];
        let selector = parse_selector_list("header + h2 + p").unwrap();
        let context = SelectorMatchContext {
            ancestors: &ancestors,
            previous_siblings: &siblings,
            ancestor_previous_siblings: &ancestor_siblings,
        };
        assert!(matches_selector_with_context(
            &selector.selectors[0],
            &paragraph,
            &context
        ));
    }

    #[test]
    fn parses_all_supported_combinators() {
        let parsed = parse_selector_list("main p > a + span ~ em").unwrap();
        assert_eq!(
            parsed.selectors[0].combinators,
            vec![
                Combinator::Descendant,
                Combinator::Child,
                Combinator::AdjacentSibling,
                Combinator::GeneralSibling,
            ]
        );
    }

    #[test]
    fn rejects_malformed_selectors_and_trailing_combinators() {
        assert!(parse_selector_list("div >").is_err());
        assert!(parse_selector_list(".").is_err());
        assert!(parse_selector_list("[class]").is_ok());
        assert!(parse_selector_list("[class^=x]").is_err());
        assert!(parse_selector_list("div,,p").is_err());
    }

    #[test]
    fn computes_document_styles_with_ancestor_and_sibling_context() {
        let document = luo_dom::parse_fragment(
            "<main><ul><li class=item>one</li><li class=item id=target>two</li></ul></main>",
        )
        .unwrap();
        let rules = parse_stylesheet(
            "main .item { color: red } li + li { font-weight: bold } #target { color: blue }",
        )
        .unwrap();
        let styled = compute_document_styles(&document, &rules);
        let main = &styled.children[0];
        let list = &main.children[0];
        let first = &list.children[0];
        let second = &list.children[1];

        assert!(matches!(
            first.style.get("color").and_then(|tokens| tokens.first()).map(|token| &token.kind),
            Some(TokenKind::Ident(value)) if value == "red"
        ));
        assert!(matches!(
            second.style.get("color").and_then(|tokens| tokens.first()).map(|token| &token.kind),
            Some(TokenKind::Ident(value)) if value == "blue"
        ));
        assert!(second.style.get("font-weight").is_some());
    }

    #[test]
    fn inline_style_overrides_selector_and_inherits_to_text_nodes() {
        let document =
            luo_dom::parse_fragment("<div class=box style='color: blue'><span>text</span></div>")
                .unwrap();
        let rules = parse_stylesheet(".box { color: red }").unwrap();
        let styled = compute_document_styles(&document, &rules);
        let div = &styled.children[0];
        let span = &div.children[0];
        let text = &span.children[0];

        assert!(matches!(
            div.style.get("color").and_then(|tokens| tokens.first()).map(|token| &token.kind),
            Some(TokenKind::Ident(value)) if value == "blue"
        ));
        assert_eq!(span.style.get("color"), div.style.get("color"));
        assert_eq!(text.style.get("color"), div.style.get("color"));
    }

    #[test]
    fn matches_type_id_class_and_attribute_selectors() {
        let node = element(
            "button",
            &[("id", "save"), ("class", "primary wide"), ("disabled", "")],
        );
        let selectors = parse_selector_list("button#save.primary.wide[disabled]").unwrap();
        assert!(matches_selector(&selectors.selectors[0], &node, &[], &[]));
        let wrong = parse_selector_list("button#cancel").unwrap();
        assert!(!matches_selector(&wrong.selectors[0], &node, &[], &[]));
    }

    #[test]
    fn matches_child_and_descendant_combinators() {
        let root = element("main", &[("id", "root")]);
        let section = element("section", &[]);
        let paragraph = element("p", &[("class", "lead")]);
        let ancestors = [&root, &section];
        let child = parse_selector_list("section > p.lead").unwrap();
        let descendant = parse_selector_list("#root p.lead").unwrap();
        assert!(matches_selector(
            &child.selectors[0],
            &paragraph,
            &ancestors,
            &[]
        ));
        assert!(matches_selector(
            &descendant.selectors[0],
            &paragraph,
            &ancestors,
            &[]
        ));
    }

    #[test]
    fn matches_adjacent_and_general_sibling_combinators() {
        let previous = element("h2", &[("class", "title")]);
        let previous_two = element("div", &[]);
        let current = element("p", &[]);
        let siblings = [&previous_two, &previous];
        let adjacent = parse_selector_list(".title + p").unwrap();
        let general = parse_selector_list("div ~ p").unwrap();
        assert!(matches_selector(
            &adjacent.selectors[0],
            &current,
            &[],
            &siblings
        ));
        assert!(matches_selector(
            &general.selectors[0],
            &current,
            &[],
            &siblings
        ));
    }

    fn rule(selector: &str, declarations: &str, source_order: u64) -> StyleRule {
        StyleRule {
            selectors: parse_selector_list(selector).unwrap(),
            declarations: parse_declarations(declarations).unwrap(),
            source_order,
        }
    }

    fn token_value(style: &CascadedStyle, property: &str) -> String {
        style
            .get(property)
            .unwrap()
            .value
            .iter()
            .map(|token| match &token.kind {
                TokenKind::Ident(value) | TokenKind::String(value) | TokenKind::Number(value) => {
                    value.clone()
                }
                TokenKind::Whitespace => " ".into(),
                other => format!("{other:?}"),
            })
            .collect::<String>()
            .trim()
            .to_string()
    }

    #[test]
    fn parses_stylesheet_rules_and_source_order() {
        let rules = parse_stylesheet("p { color: red } .note { color: blue; margin: 0 }").unwrap();
        assert_eq!(rules.len(), 2);
        assert_eq!(rules[0].source_order, 0);
        assert_eq!(rules[1].source_order, 1);
        assert_eq!(rules[0].declarations.len(), 1);
        assert_eq!(rules[1].declarations.len(), 2);
    }

    #[test]
    fn skips_at_rules_without_evaluating_nested_rules() {
        let rules = parse_stylesheet(
            r#"@charset "utf-8"; @media screen { p { color: red } } p { color: blue }"#,
        )
        .unwrap();
        assert_eq!(rules.len(), 1);
        assert_eq!(rules[0].source_order, 0);
    }

    #[test]
    fn handles_nested_curly_blocks_inside_custom_property_values() {
        let rules = parse_stylesheet("div { --data: { color: red; }; color: blue }").unwrap();
        assert_eq!(rules.len(), 1);
        assert_eq!(rules[0].declarations.len(), 2);
    }

    #[test]
    fn rejects_unbalanced_stylesheet_braces() {
        assert!(matches!(
            parse_stylesheet("p { color: red"),
            Err(StyleSheetError::UnterminatedBlock { .. })
        ));
        assert!(matches!(
            parse_stylesheet("}"),
            Err(StyleSheetError::UnexpectedClosingBrace { .. })
        ));
    }

    #[test]
    fn computes_selector_specificity() {
        let selector = parse_selector_list("main#app.card[data-kind=primary]").unwrap();
        assert_eq!(
            selector_specificity(&selector.selectors[0]),
            Specificity {
                inline: 0,
                ids: 1,
                classes: 2,
                types: 1,
            }
        );
    }

    #[test]
    fn cascades_by_specificity_then_source_order() {
        let node = element("p", &[("id", "intro"), ("class", "lead")]);
        let rules = vec![
            rule("p", "color: blue", 1),
            rule(".lead", "color: green", 2),
            rule("#intro", "color: red", 3),
            rule("#intro", "background: black", 4),
        ];
        let context = SelectorMatchContext {
            ancestors: &[],
            previous_siblings: &[],
            ancestor_previous_siblings: &[],
        };
        let style = cascade_for_element(&node, &context, &rules, &[]);
        assert_eq!(token_value(&style, "color"), "red");
        assert_eq!(token_value(&style, "background"), "black");
    }

    #[test]
    fn important_declarations_beat_normal_declarations() {
        let node = element("p", &[("id", "target")]);
        let rules = vec![
            rule("#target", "color: red", 1),
            rule("p", "color: blue !important", 2),
        ];
        let context = SelectorMatchContext {
            ancestors: &[],
            previous_siblings: &[],
            ancestor_previous_siblings: &[],
        };
        let style = cascade_for_element(&node, &context, &rules, &[]);
        assert_eq!(token_value(&style, "color"), "blue");
        assert!(style.get("color").unwrap().important);
    }

    #[test]
    fn inline_style_wins_over_normal_author_rules() {
        let node = element("p", &[]);
        let rules = vec![rule("#target", "color: red", 10)];
        let inline = parse_declarations("color: purple").unwrap();
        let context = SelectorMatchContext {
            ancestors: &[],
            previous_siblings: &[],
            ancestor_previous_siblings: &[],
        };
        let style = cascade_for_element(&node, &context, &rules, &inline);
        assert_eq!(token_value(&style, "color"), "purple");
        assert_eq!(style.get("color").unwrap().specificity.inline, 1);
    }

    #[test]
    fn later_declaration_wins_within_same_rule() {
        let node = element("p", &[]);
        let rules = vec![rule("p", "color: red; color: orange", 1)];
        let context = SelectorMatchContext {
            ancestors: &[],
            previous_siblings: &[],
            ancestor_previous_siblings: &[],
        };
        let style = cascade_for_element(&node, &context, &rules, &[]);
        assert_eq!(token_value(&style, "color"), "orange");
    }

    #[test]
    fn custom_property_names_remain_case_sensitive() {
        let node = element("p", &[]);
        let rules = vec![rule("p", "--Theme: dark; --theme: light", 1)];
        let context = SelectorMatchContext {
            ancestors: &[],
            previous_siblings: &[],
            ancestor_previous_siblings: &[],
        };
        let style = cascade_for_element(&node, &context, &rules, &[]);
        assert_eq!(token_value(&style, "--Theme"), "dark");
        assert_eq!(token_value(&style, "--theme"), "light");
    }

    #[test]
    fn parses_basic_declaration_list() {
        let declarations = parse_declarations("color: red; margin: 0 2px").unwrap();
        assert_eq!(declarations.len(), 2);
        assert_eq!(declarations[0].property, "color");
        assert_eq!(declarations[0].value.len(), 1);
        assert_eq!(
            declarations[0].value[0].kind,
            TokenKind::Ident("red".into())
        );
        assert!(!declarations[0].important);
        assert_eq!(declarations[1].property, "margin");
    }

    #[test]
    fn parses_important_case_insensitively() {
        let declarations = parse_declarations("color: red !IMPORTANT;").unwrap();
        assert_eq!(declarations.len(), 1);
        assert!(declarations[0].important);
        assert_eq!(declarations[0].value.len(), 1);
        assert_eq!(
            declarations[0].value[0].kind,
            TokenKind::Ident("red".into())
        );
    }

    #[test]
    fn allows_whitespace_between_important_marker_and_keyword() {
        let declarations = parse_declarations("color: red !   important").unwrap();
        assert_eq!(declarations.len(), 1);
        assert!(declarations[0].important);
        assert_eq!(declarations[0].value.len(), 1);
    }

    #[test]
    fn keeps_semicolons_inside_functions_and_brackets() {
        let declarations = parse_declarations(
            "background: image-set(url(\"a;b.png\") 1x); --payload: [a;b]; color: blue",
        )
        .unwrap();
        assert_eq!(declarations.len(), 3);
        assert_eq!(declarations[0].property, "background");
        assert_eq!(declarations[1].property, "--payload");
        assert_eq!(declarations[2].property, "color");
    }

    #[test]
    fn recovers_after_malformed_declarations() {
        let declarations =
            parse_declarations("broken; : no; color: blue; width 10px; height: 2px").unwrap();
        assert_eq!(declarations.len(), 2);
        assert_eq!(declarations[0].property, "color");
        assert_eq!(declarations[1].property, "height");
    }

    #[test]
    fn rejects_empty_values_and_important_without_value() {
        assert!(parse_declarations("color:; width: !important")
            .unwrap()
            .is_empty());
    }

    #[test]
    fn enforces_declaration_count_limit() {
        let input = "a:b;".repeat(MAX_DECLARATIONS + 1);
        assert_eq!(
            parse_declarations(&input),
            Err(DeclarationError::TooManyDeclarations {
                max: MAX_DECLARATIONS
            })
        );
    }

    #[test]
    fn tokenizes_basic_rule() {
        assert_eq!(
            kinds("p { color: red; }"),
            vec![
                TokenKind::Ident("p".into()),
                TokenKind::Whitespace,
                TokenKind::OpenCurly,
                TokenKind::Whitespace,
                TokenKind::Ident("color".into()),
                TokenKind::Colon,
                TokenKind::Whitespace,
                TokenKind::Ident("red".into()),
                TokenKind::Semicolon,
                TokenKind::Whitespace,
                TokenKind::CloseCurly,
            ]
        );
    }

    #[test]
    fn tokenizes_at_rules_hashes_functions_and_dimensions() {
        assert_eq!(
            kinds("@media #hero { width: calc(100% - 2px); }"),
            vec![
                TokenKind::AtKeyword("media".into()),
                TokenKind::Whitespace,
                TokenKind::Hash("hero".into()),
                TokenKind::Whitespace,
                TokenKind::OpenCurly,
                TokenKind::Whitespace,
                TokenKind::Ident("width".into()),
                TokenKind::Colon,
                TokenKind::Whitespace,
                TokenKind::Function("calc".into()),
                TokenKind::Percentage("100".into()),
                TokenKind::Whitespace,
                TokenKind::Delim('-'),
                TokenKind::Whitespace,
                TokenKind::Dimension {
                    number: "2".into(),
                    unit: "px".into()
                },
                TokenKind::CloseParen,
                TokenKind::Semicolon,
                TokenKind::Whitespace,
                TokenKind::CloseCurly,
            ]
        );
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
        assert_eq!(
            kinds("content: \"Luo\";"),
            vec![
                TokenKind::Ident("content".into()),
                TokenKind::Colon,
                TokenKind::Whitespace,
                TokenKind::String("Luo".into()),
                TokenKind::Semicolon,
            ]
        );
    }

    #[test]
    fn rejects_unterminated_strings_and_comments() {
        assert_eq!(
            tokenize("\"unfinished"),
            Err(TokenizeError::UnterminatedString { offset: 0 })
        );
        assert_eq!(
            tokenize("/* unfinished"),
            Err(TokenizeError::UnterminatedComment { offset: 0 })
        );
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
        assert_eq!(
            kinds(r".\31 0px { color: r\65 d; }"),
            vec![
                TokenKind::Delim('.'),
                TokenKind::Ident("10px".into()),
                TokenKind::Whitespace,
                TokenKind::OpenCurly,
                TokenKind::Whitespace,
                TokenKind::Ident("color".into()),
                TokenKind::Colon,
                TokenKind::Whitespace,
                TokenKind::Ident("red".into()),
                TokenKind::Semicolon,
                TokenKind::Whitespace,
                TokenKind::CloseCurly,
            ]
        );
    }

    #[test]
    fn invalid_newline_escape_does_not_start_identifier() {
        assert_eq!(
            kinds("\\\nname"),
            vec![
                TokenKind::Delim('\\'),
                TokenKind::Whitespace,
                TokenKind::Ident("name".into()),
            ]
        );
    }

    #[test]
    fn decodes_string_hex_escapes_and_line_continuations() {
        assert_eq!(
            kinds("content: \"\\4c uo\\\n Kai\";"),
            vec![
                TokenKind::Ident("content".into()),
                TokenKind::Colon,
                TokenKind::Whitespace,
                TokenKind::String("Luo Kai".into()),
                TokenKind::Semicolon,
            ]
        );
    }

    #[test]
    fn survives_deterministic_arbitrary_utf8_inputs() {
        for seed in 0u32..128 {
            let mut state = seed.wrapping_add(0x9e37_79b9);
            let mut bytes = Vec::with_capacity(256);
            for _ in 0..256 {
                state = state.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                bytes.push((state >> 24) as u8);
            }
            let input = String::from_utf8_lossy(&bytes).into_owned();

            if let Ok(tokens) = tokenize(&input) {
                for token in &tokens {
                    assert!(token.start <= token.end);
                    assert!(token.end <= input.len());
                    assert!(input.is_char_boundary(token.start));
                    assert!(input.is_char_boundary(token.end));
                }
                let empty_style = ComputedStyle {
                    properties: BTreeMap::new(),
                };
                let _ = resolve_custom_properties(&empty_style, &tokens);
            }

            // Malformed input is allowed to return a bounded error, but must
            // never panic or produce out-of-range token spans.
            let _ = parse_declarations(&input);
        }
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

    #[test]
    fn computed_style_resolves_inheritance_and_unset() {
        let parent = ComputedStyle {
            properties: BTreeMap::from([
                ("color".into(), tokenize("rebeccapurple").unwrap()),
                ("display".into(), tokenize("block").unwrap()),
                ("--theme".into(), tokenize("violet").unwrap()),
            ]),
        };
        let cascade = CascadedStyle {
            properties: BTreeMap::from([
                (
                    "color".into(),
                    CascadedValue {
                        value: tokenize("unset").unwrap(),
                        important: false,
                        specificity: Specificity::default(),
                        source_order: 0,
                        declaration_order: 0,
                    },
                ),
                (
                    "display".into(),
                    CascadedValue {
                        value: tokenize("unset").unwrap(),
                        important: false,
                        specificity: Specificity::default(),
                        source_order: 0,
                        declaration_order: 1,
                    },
                ),
                (
                    "--theme".into(),
                    CascadedValue {
                        value: tokenize("unset").unwrap(),
                        important: false,
                        specificity: Specificity::default(),
                        source_order: 0,
                        declaration_order: 2,
                    },
                ),
            ]),
        };
        let computed = compute_style(&cascade, Some(&parent));
        assert_eq!(
            computed.get("color"),
            Some(tokenize("rebeccapurple").unwrap().as_slice())
        );
        assert_eq!(
            computed.get("display"),
            Some(tokenize("inline").unwrap().as_slice())
        );
        assert_eq!(
            computed.get("--theme"),
            Some(tokenize("violet").unwrap().as_slice())
        );
    }

    #[test]
    fn computed_style_initial_keyword_and_revert_boundary() {
        let cascade = CascadedStyle {
            properties: BTreeMap::from([
                (
                    "font-weight".into(),
                    CascadedValue {
                        value: tokenize("initial").unwrap(),
                        important: false,
                        specificity: Specificity::default(),
                        source_order: 0,
                        declaration_order: 0,
                    },
                ),
                (
                    "color".into(),
                    CascadedValue {
                        value: tokenize("revert").unwrap(),
                        important: false,
                        specificity: Specificity::default(),
                        source_order: 0,
                        declaration_order: 1,
                    },
                ),
            ]),
        };
        let computed = compute_style(&cascade, None);
        assert_eq!(
            computed.get("font-weight"),
            Some(tokenize("normal").unwrap().as_slice())
        );
        assert_eq!(
            computed.get("color"),
            Some(tokenize("revert").unwrap().as_slice())
        );
    }

    #[test]
    fn resolves_custom_property_values_and_nested_fallbacks() {
        let style = ComputedStyle {
            properties: BTreeMap::from([
                ("--brand".into(), tokenize("rebeccapurple").unwrap()),
                ("--spacing".into(), tokenize("calc(2px + 1em)").unwrap()),
            ]),
        };
        let input =
            tokenize("color: var(--brand); margin: var(--missing, var(--spacing, 4px))").unwrap();
        let resolved = resolve_custom_properties(&style, &input).unwrap();
        let kinds: Vec<TokenKind> = resolved.into_iter().map(|token| token.kind).collect();
        assert!(kinds.contains(&TokenKind::Ident("rebeccapurple".into())));
        assert!(kinds.contains(&TokenKind::Dimension {
            number: "2".into(),
            unit: "px".into()
        }));
    }

    #[test]
    fn uses_fallback_for_missing_and_cyclic_custom_properties() {
        let style = ComputedStyle {
            properties: BTreeMap::from([
                ("--a".into(), tokenize("var(--b)").unwrap()),
                ("--b".into(), tokenize("var(--a)").unwrap()),
            ]),
        };
        let missing =
            resolve_custom_properties(&style, &tokenize("var(--not-found, 7px)").unwrap()).unwrap();
        assert!(missing.iter().any(|token| matches!(
            token.kind,
            TokenKind::Dimension { ref number, ref unit } if number == "7" && unit == "px"
        )));

        let cyclic =
            resolve_custom_properties(&style, &tokenize("var(--a, 9px)").unwrap()).unwrap();
        assert!(cyclic.iter().any(|token| matches!(
            token.kind,
            TokenKind::Dimension { ref number, ref unit } if number == "9" && unit == "px"
        )));
    }

    #[test]
    fn reports_invalid_var_syntax_and_missing_values_without_fallback() {
        let style = ComputedStyle {
            properties: BTreeMap::new(),
        };
        assert_eq!(
            resolve_custom_properties(&style, &tokenize("var(color)").unwrap()),
            Err(VariableResolutionError::InvalidVarFunction)
        );
        assert_eq!(
            resolve_custom_properties(&style, &tokenize("var(--missing)").unwrap()),
            Err(VariableResolutionError::MissingCustomProperty(
                "--missing".into()
            ))
        );
    }

    #[test]
    fn bounds_custom_property_expanded_token_count() {
        let mut properties = BTreeMap::new();
        properties.insert("--v0".into(), tokenize("x").unwrap());
        for index in 1..=17 {
            let previous = format!("var(--v{}) var(--v{})", index - 1, index - 1);
            properties.insert(format!("--v{index}"), tokenize(&previous).unwrap());
        }
        let style = ComputedStyle { properties };
        assert_eq!(
            resolve_custom_properties(&style, &tokenize("var(--v17)").unwrap()),
            Err(VariableResolutionError::ExpansionTokenLimitExceeded)
        );
    }

    #[test]
    fn bounds_custom_property_expansion_depth() {
        let mut properties = BTreeMap::new();
        for index in 0..(MAX_VAR_EXPANSION_DEPTH + 2) {
            let next = format!("--v{}", index + 1);
            properties.insert(
                format!("--v{index}"),
                tokenize(&format!("var({next})")).unwrap(),
            );
        }
        properties.insert(
            format!("--v{}", MAX_VAR_EXPANSION_DEPTH + 2),
            tokenize("done").unwrap(),
        );
        let style = ComputedStyle { properties };
        assert_eq!(
            resolve_custom_properties(&style, &tokenize("var(--v0)").unwrap()),
            Err(VariableResolutionError::ExpansionDepthExceeded)
        );
    }

    #[test]
    fn resolves_supported_css_length_units_and_keeps_percentages_relative() {
        let context = LengthContext {
            font_size_px: 16.0,
            root_font_size_px: 20.0,
            viewport_width_px: 1200.0,
            viewport_height_px: 800.0,
        };
        assert_eq!(
            resolve_length(&tokenize("12px").unwrap(), context),
            LengthResolution::Pixels(12.0)
        );
        assert_eq!(
            resolve_length(&tokenize("2em").unwrap(), context),
            LengthResolution::Pixels(32.0)
        );
        assert_eq!(
            resolve_length(&tokenize("1.5rem").unwrap(), context),
            LengthResolution::Pixels(30.0)
        );
        assert_eq!(
            resolve_length(&tokenize("10vw").unwrap(), context),
            LengthResolution::Pixels(120.0)
        );
        assert_eq!(
            resolve_length(&tokenize("25vh").unwrap(), context),
            LengthResolution::Pixels(200.0)
        );
        assert_eq!(
            resolve_length(&tokenize("50%").unwrap(), context),
            LengthResolution::Percentage(50.0)
        );
        assert_eq!(
            resolve_length(&tokenize("0").unwrap(), context),
            LengthResolution::Pixels(0.0)
        );
    }

    #[test]
    fn rejects_non_finite_length_values_and_marks_unknown_units() {
        let context = LengthContext {
            font_size_px: 16.0,
            root_font_size_px: 16.0,
            viewport_width_px: 100.0,
            viewport_height_px: 100.0,
        };
        assert_eq!(
            resolve_length(&tokenize("1e999px").unwrap(), context),
            LengthResolution::InvalidNumber
        );
        assert_eq!(
            resolve_length(&tokenize("2qu").unwrap(), context),
            LengthResolution::UnsupportedUnit("qu".into())
        );
    }
}
