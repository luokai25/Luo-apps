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
            Self::TooManyDeclarations { max } => write!(f, "CSS declaration limit exceeded ({max})"),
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
    let start_index = segment.iter().position(|token| !is_whitespace(&token.kind))?;
    let end_index = segment.iter().rposition(|token| !is_whitespace(&token.kind))? + 1;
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
            Self::TooManySelectorGroups { max } => write!(f, "selector group limit exceeded ({max})"),
            Self::TooManySelectorCompounds { max } => write!(f, "selector compound limit exceeded ({max})"),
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
                return Err(SelectorError::InvalidSelector { offset: token.start });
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
        return Err(SelectorError::InvalidSelector { offset: input.len() });
    }
    groups.push(current);
    if groups.len() > MAX_SELECTOR_GROUPS {
        return Err(SelectorError::TooManySelectorGroups { max: MAX_SELECTOR_GROUPS });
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
        if cursor == tokens.len() { break; }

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
            return Err(SelectorError::TooManySelectorCompounds { max: MAX_SELECTOR_COMPOUNDS });
        }
    }

    if compounds.len() != combinators.len() + 1 {
        return Err(selector_error_at(tokens, cursor.saturating_sub(1)));
    }
    Ok(ComplexSelector { compounds, combinators })
}

fn parse_compound_selector(tokens: &[Token], cursor: &mut usize) -> Result<CompoundSelector, SelectorError> {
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
        },
        _ => {}
    }

    loop {
        if *cursor >= tokens.len() { break; }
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
                if matches!(tokens.get(*cursor).map(|token| &token.kind), Some(TokenKind::CloseSquare)) {
                    *cursor += 1;
                    compound.simples.push(SimpleSelector::AttributeExists(name));
                    continue;
                }
                if !matches!(tokens.get(*cursor).map(|token| &token.kind), Some(TokenKind::Delim('='))) {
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
                if !matches!(tokens.get(*cursor).map(|token| &token.kind), Some(TokenKind::CloseSquare)) {
                    return Err(SelectorError::InvalidSelector { offset });
                }
                *cursor += 1;
                compound.simples.push(SimpleSelector::AttributeEquals(name, value));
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
    while *cursor < tokens.len() && is_whitespace(&tokens[*cursor].kind) { *cursor += 1; }
    *cursor > start
}

fn selector_error_at(tokens: &[Token], index: usize) -> SelectorError {
    SelectorError::InvalidSelector { offset: tokens.get(index).map_or(0, |token| token.start) }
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
    matches_selector_with_context(selector, element, &SelectorMatchContext {
        ancestors,
        previous_siblings,
        ancestor_previous_siblings: &[],
    })
}

pub fn matches_selector_with_context(
    selector: &ComplexSelector,
    element: &luo_dom::Node,
    context: &SelectorMatchContext<'_>,
) -> bool {
    if selector.compounds.is_empty() { return false; }
    matches_selector_at(
        selector, selector.compounds.len() - 1, element,
        context.ancestors, context.ancestor_previous_siblings, context.previous_siblings,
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
    if !matches_compound_selector(&selector.compounds[index], element) { return false; }
    if index == 0 { return true; }

    match selector.combinators[index - 1] {
        Combinator::Child => {
            let Some(parent_index) = ancestors.len().checked_sub(1) else { return false; };
            matches_selector_at(
                selector, index - 1, ancestors[parent_index], &ancestors[..parent_index],
                &ancestor_previous_siblings[..ancestor_previous_siblings.len().min(parent_index)],
                ancestor_previous_siblings.get(parent_index).copied().unwrap_or(&[]),
            )
        }
        Combinator::Descendant => ancestors.iter().enumerate().rev().any(|(i, ancestor)| {
            matches_selector_at(
                selector, index - 1, ancestor, &ancestors[..i],
                &ancestor_previous_siblings[..ancestor_previous_siblings.len().min(i)],
                ancestor_previous_siblings.get(i).copied().unwrap_or(&[]),
            )
        }),
        Combinator::AdjacentSibling => {
            let Some(previous_index) = previous_siblings.len().checked_sub(1) else { return false; };
            matches_selector_at(
                selector, index - 1, previous_siblings[previous_index], ancestors,
                ancestor_previous_siblings, &previous_siblings[..previous_index],
            )
        }
        Combinator::GeneralSibling => previous_siblings.iter().enumerate().rev().any(|(i, sibling)| {
            matches_selector_at(
                selector, index - 1, sibling, ancestors,
                ancestor_previous_siblings, &previous_siblings[..i],
            )
        }),
    }
}

fn matches_compound_selector(compound: &CompoundSelector, node: &luo_dom::Node) -> bool {
    let (tag, attributes) = match node {
        luo_dom::Node::Element { tag, attributes, .. } => (tag, attributes),
        luo_dom::Node::Document { .. } | luo_dom::Node::Text(_) => return false,
    };
    if compound.type_name.as_ref().is_some_and(|name| !tag.eq_ignore_ascii_case(name)) {
        return false;
    }
    compound.simples.iter().all(|simple| match simple {
        SimpleSelector::Id(value) => attributes.iter().any(|(name, actual)| name.eq_ignore_ascii_case("id") && actual == value),
        SimpleSelector::Class(value) => attributes.iter().any(|(name, actual)| {
            name.eq_ignore_ascii_case("class") && actual.split_ascii_whitespace().any(|class| class == value)
        }),
        SimpleSelector::AttributeExists(name) => attributes.iter().any(|(actual, _)| actual.eq_ignore_ascii_case(name)),
        SimpleSelector::AttributeEquals(name, value) => attributes.iter().any(|(actual, actual_value)| {
            actual.eq_ignore_ascii_case(name) && actual_value == value
        }),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(input: &str) -> Vec<TokenKind> {
        tokenize(input).unwrap().into_iter().map(|token| token.kind).collect()
    }


    fn element(tag: &str, attributes: &[(&str, &str)]) -> luo_dom::Node {
        luo_dom::Node::Element {
            tag: tag.into(),
            attributes: attributes.iter().map(|(name, value)| ((*name).into(), (*value).into())).collect(),
            children: Vec::new(),
        }
    }

    #[test]
    fn parses_selector_lists_and_compounds() {
        let parsed = parse_selector_list("main#app.shell, p.note[data-kind=lead]").unwrap();
        assert_eq!(parsed.selectors.len(), 2);
        assert_eq!(parsed.selectors[0].compounds[0].type_name.as_deref(), Some("main"));
        assert_eq!(parsed.selectors[0].compounds[0].simples.len(), 2);
        assert_eq!(parsed.selectors[1].compounds[0].simples.len(), 2);
    }

    #[test]
    fn supports_universal_selectors() {
        let node = element("article", &[("class", "card")]);
        let universal = parse_selector_list("*").unwrap();
        let universal_class = parse_selector_list("*.card").unwrap();
        assert!(matches_selector(&universal.selectors[0], &node, &[], &[]));
        assert!(matches_selector(&universal_class.selectors[0], &node, &[], &[]));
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
        assert!(matches_selector_with_context(&selector.selectors[0], &paragraph, &context));
    }

    #[test]
    fn parses_all_supported_combinators() {
        let parsed = parse_selector_list("main p > a + span ~ em").unwrap();
        assert_eq!(parsed.selectors[0].combinators, vec![
            Combinator::Descendant, Combinator::Child,
            Combinator::AdjacentSibling, Combinator::GeneralSibling,
        ]);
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
    fn matches_type_id_class_and_attribute_selectors() {
        let node = element("button", &[("id", "save"), ("class", "primary wide"), ("disabled", "")]);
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
        assert!(matches_selector(&child.selectors[0], &paragraph, &ancestors, &[]));
        assert!(matches_selector(&descendant.selectors[0], &paragraph, &ancestors, &[]));
    }

    #[test]
    fn matches_adjacent_and_general_sibling_combinators() {
        let previous = element("h2", &[("class", "title")]);
        let previous_two = element("div", &[]);
        let current = element("p", &[]);
        let siblings = [&previous_two, &previous];
        let adjacent = parse_selector_list(".title + p").unwrap();
        let general = parse_selector_list("div ~ p").unwrap();
        assert!(matches_selector(&adjacent.selectors[0], &current, &[], &siblings));
        assert!(matches_selector(&general.selectors[0], &current, &[], &siblings));
    }

    #[test]
    fn parses_basic_declaration_list() {
        let declarations = parse_declarations("color: red; margin: 0 2px").unwrap();
        assert_eq!(declarations.len(), 2);
        assert_eq!(declarations[0].property, "color");
        assert_eq!(declarations[0].value.len(), 1);
        assert_eq!(declarations[0].value[0].kind, TokenKind::Ident("red".into()));
        assert!(!declarations[0].important);
        assert_eq!(declarations[1].property, "margin");
    }

    #[test]
    fn parses_important_case_insensitively() {
        let declarations = parse_declarations("color: red !IMPORTANT;").unwrap();
        assert_eq!(declarations.len(), 1);
        assert!(declarations[0].important);
        assert_eq!(declarations[0].value.len(), 1);
        assert_eq!(declarations[0].value[0].kind, TokenKind::Ident("red".into()));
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
            "background: image-set(url(\"a;b.png\") 1x); --payload: [a;b]; color: blue"
        ).unwrap();
        assert_eq!(declarations.len(), 3);
        assert_eq!(declarations[0].property, "background");
        assert_eq!(declarations[1].property, "--payload");
        assert_eq!(declarations[2].property, "color");
    }

    #[test]
    fn recovers_after_malformed_declarations() {
        let declarations = parse_declarations("broken; : no; color: blue; width 10px; height: 2px").unwrap();
        assert_eq!(declarations.len(), 2);
        assert_eq!(declarations[0].property, "color");
        assert_eq!(declarations[1].property, "height");
    }

    #[test]
    fn rejects_empty_values_and_important_without_value() {
        assert!(parse_declarations("color:; width: !important").unwrap().is_empty());
    }

    #[test]
    fn enforces_declaration_count_limit() {
        let input = "a:b;".repeat(MAX_DECLARATIONS + 1);
        assert_eq!(
            parse_declarations(&input),
            Err(DeclarationError::TooManyDeclarations { max: MAX_DECLARATIONS })
        );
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
        assert_eq!(kinds("\\\nname"), vec![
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
                for token in tokens {
                    assert!(token.start <= token.end);
                    assert!(token.end <= input.len());
                    assert!(input.is_char_boundary(token.start));
                    assert!(input.is_char_boundary(token.end));
                }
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
}
