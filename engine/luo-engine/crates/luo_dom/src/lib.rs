//! Minimal, dependency-free DOM foundation for Luo Engine.
//!
//! This is a deliberately limited fragment parser, not an HTML5 parser.
//! It must not be used to render untrusted production web content.

use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Node {
    Document { children: Vec<Node> },
    Element {
        tag: String,
        attributes: Vec<(String, String)>,
        children: Vec<Node>,
    },
    Text(String),
}

impl Node {
    pub fn children(&self) -> &[Node] {
        match self {
            Self::Document { children } | Self::Element { children, .. } => children,
            Self::Text(_) => &[],
        }
    }

    pub fn text_content(&self) -> String {
        match self {
            Self::Text(value) => value.clone(),
            Self::Document { children } | Self::Element { children, .. } => {
                children.iter().map(Self::text_content).collect()
            }
        }
    }

    pub fn find_first(&self, name: &str) -> Option<&Node> {
        match self {
            Self::Element { tag, children, .. } => {
                if tag == name {
                    return Some(self);
                }
                children.iter().find_map(|child| child.find_first(name))
            }
            Self::Document { children } => {
                children.iter().find_map(|child| child.find_first(name))
            }
            Self::Text(_) => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ParseError {
    MalformedTag,
    UnexpectedClosingTag,
    UnclosedElement(String),
}

impl fmt::Display for ParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::MalformedTag => write!(f, "malformed tag"),
            Self::UnexpectedClosingTag => write!(f, "unexpected closing tag"),
            Self::UnclosedElement(tag) => write!(f, "unclosed element: {tag}"),
        }
    }
}

impl std::error::Error for ParseError {}

/// Parses a tiny HTML-like fragment subset.
///
/// Supported: basic start/end tags, simple attributes, text, comments, and
/// HTML void elements. Unsupported: entities, doctypes, raw-text elements,
/// namespaces, full HTML error recovery, and the standard tree-construction
/// algorithm. Closing tags must match the current open element.
pub fn parse_fragment(input: &str) -> Result<Node, ParseError> {
    let mut stack = vec![Node::Document { children: Vec::new() }];
    let mut cursor = 0;

    while cursor < input.len() {
        let rest = &input[cursor..];

        if rest.starts_with("<!--") {
            match rest.find("-->") {
                Some(end) => cursor += end + 3,
                None => break,
            }
            continue;
        }

        if rest.starts_with("</") {
            let end = rest.find('>').ok_or(ParseError::MalformedTag)?;
            let name = rest[2..end].trim().to_ascii_lowercase();
            if stack.len() == 1 {
                return Err(ParseError::UnexpectedClosingTag);
            }
            let is_match = matches!(
                stack.last(),
                Some(Node::Element { tag, .. }) if tag == &name
            );
            if !is_match {
                return Err(ParseError::UnexpectedClosingTag);
            }
            let completed = stack.pop().ok_or(ParseError::UnexpectedClosingTag)?;
            append_child(stack.last_mut().ok_or(ParseError::MalformedTag)?, completed);
            cursor += end + 1;
            continue;
        }

        if rest.starts_with('<') {
            let end = rest.find('>').ok_or(ParseError::MalformedTag)?;
            let inside = rest[1..end].trim();
            let self_closing = inside.ends_with('/');
            let body = inside.strip_suffix('/').unwrap_or(inside).trim();
            let (tag, attributes) = parse_start_tag(body)?;
            let element = Node::Element {
                tag: tag.clone(),
                attributes,
                children: Vec::new(),
            };
            if self_closing || is_void(&tag) {
                append_child(stack.last_mut().ok_or(ParseError::MalformedTag)?, element);
            } else {
                stack.push(element);
            }
            cursor += end + 1;
            continue;
        }

        let next = rest.find('<').unwrap_or(rest.len());
        if next == 0 {
            return Err(ParseError::MalformedTag);
        }
        append_child(
            stack.last_mut().ok_or(ParseError::MalformedTag)?,
            Node::Text(rest[..next].to_string()),
        );
        cursor += next;
    }

    while stack.len() > 1 {
        let node = stack.pop().ok_or(ParseError::MalformedTag)?;
        let tag = match &node {
            Node::Element { tag, .. } => tag.clone(),
            _ => return Err(ParseError::MalformedTag),
        };
        if !is_void(&tag) {
            return Err(ParseError::UnclosedElement(tag));
        }
        append_child(stack.last_mut().ok_or(ParseError::MalformedTag)?, node);
    }

    stack.pop().ok_or(ParseError::MalformedTag)
}

fn append_child(parent: &mut Node, child: Node) {
    match parent {
        Node::Document { children } | Node::Element { children, .. } => children.push(child),
        Node::Text(_) => {}
    }
}

fn parse_start_tag(input: &str) -> Result<(String, Vec<(String, String)>), ParseError> {
    let mut chars = input.char_indices().peekable();
    let mut tag_end = 0;
    while let Some((index, ch)) = chars.peek().copied() {
        if ch.is_whitespace() {
            break;
        }
        tag_end = index + ch.len_utf8();
        chars.next();
    }
    let tag = input[..tag_end].to_ascii_lowercase();
    if tag.is_empty() || !tag.chars().all(|ch| ch.is_ascii_alphanumeric() || ch == '-') {
        return Err(ParseError::MalformedTag);
    }

    let mut attributes = Vec::new();
    let mut rest = input[tag_end..].trim();
    while !rest.is_empty() {
        let end = rest.find(char::is_whitespace).unwrap_or(rest.len());
        let token = &rest[..end];
        rest = rest[end..].trim();
        if token.is_empty() {
            continue;
        }
        let (name, value) = match token.split_once('=') {
            Some((name, value)) => (
                name.to_ascii_lowercase(),
                value.trim_matches(|ch| ch == '"' || ch == '\'').to_string(),
            ),
            None => (token.to_ascii_lowercase(), String::new()),
        };
        attributes.push((name, value));
    }
    Ok((tag, attributes))
}

fn is_void(tag: &str) -> bool {
    matches!(
        tag,
        "area" | "base" | "br" | "col" | "embed" | "hr" | "img" | "input"
            | "link" | "meta" | "param" | "source" | "track" | "wbr"
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_nested_elements_and_text() {
        let document = parse_fragment("<main><h1>Luo</h1><p>Engine</p></main>").unwrap();
        assert_eq!(document.text_content(), "LuoEngine");
        assert!(document.find_first("h1").is_some());
    }

    #[test]
    fn parses_attributes_and_void_elements() {
        let document =
            parse_fragment(r#"<img src="logo.png"><p class=lead>Ready</p>"#).unwrap();
        let image = document.find_first("img").unwrap();
        assert!(matches!(
            image,
            Node::Element { attributes, .. }
                if attributes.contains(&("src".into(), "logo.png".into()))
        ));
        assert_eq!(document.text_content(), "Ready");
    }

    #[test]
    fn skips_comments() {
        let document = parse_fragment("A<!-- ignored -->B").unwrap();
        assert_eq!(document.text_content(), "AB");
    }

    #[test]
    fn rejects_mismatched_closing_tags() {
        assert_eq!(
            parse_fragment("<div></span>"),
            Err(ParseError::UnexpectedClosingTag)
        );
    }

    #[test]
    fn rejects_unclosed_elements() {
        assert_eq!(
            parse_fragment("<section>text"),
            Err(ParseError::UnclosedElement("section".into()))
        );
    }

    #[test]
    fn preserves_utf8_text() {
        let document = parse_fragment("<p>مرحبا Luo</p>").unwrap();
        assert_eq!(document.text_content(), "مرحبا Luo");
    }
}
