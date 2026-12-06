//! DOM tree and limited fragment parser for Luo Engine.
//!
//! This crate is an experimental foundation, not an HTML5 implementation.
//! It must not be used to render untrusted production web content.

pub mod tokenizer;

pub use tokenizer::{tokenize, Token, TokenizeError};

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

    pub fn attribute(&self, name: &str) -> Option<&str> {
        match self {
            Self::Element { attributes, .. } => attributes
                .iter()
                .find(|(attribute_name, _)| attribute_name == name)
                .map(|(_, value)| value.as_str()),
            Self::Document { .. } | Self::Text(_) => None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ParseError {
    Tokenize(TokenizeError),
    UnexpectedClosingTag(String),
    UnclosedElement(String),
}

impl fmt::Display for ParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Tokenize(error) => write!(f, "tokenization failed: {error}"),
            Self::UnexpectedClosingTag(tag) => write!(f, "unexpected closing tag: {tag}"),
            Self::UnclosedElement(tag) => write!(f, "unclosed element: {tag}"),
        }
    }
}

impl std::error::Error for ParseError {}

impl From<TokenizeError> for ParseError {
    fn from(error: TokenizeError) -> Self {
        Self::Tokenize(error)
    }
}

/// Parses the supported HTML-like fragment subset using the tokenizer.
///
/// Comments and doctypes are currently discarded. Closing tags must match
/// the most recently opened non-void element. This strict stack behavior is
/// intentionally simpler than the HTML Living Standard tree builder.
pub fn parse_fragment(input: &str) -> Result<Node, ParseError> {
    let tokens = tokenize(input)?;
    let mut stack = vec![Node::Document { children: Vec::new() }];

    for token in tokens {
        match token {
            Token::Text(value) => {
                append_child(
                    stack.last_mut().expect("document root is always present"),
                    Node::Text(value),
                );
            }
            Token::Comment(_) | Token::Doctype(_) => {}
            Token::StartTag {
                name,
                attributes,
                self_closing,
            } => {
                let element = Node::Element {
                    tag: name.clone(),
                    attributes,
                    children: Vec::new(),
                };
                if self_closing || is_void(&name) {
                    append_child(
                        stack.last_mut().expect("document root is always present"),
                        element,
                    );
                } else {
                    stack.push(element);
                }
            }
            Token::EndTag { name } => {
                if stack.len() == 1 {
                    return Err(ParseError::UnexpectedClosingTag(name));
                }
                let matches_open = matches!(
                    stack.last(),
                    Some(Node::Element { tag, .. }) if tag == &name
                );
                if !matches_open {
                    return Err(ParseError::UnexpectedClosingTag(name));
                }
                let completed = stack.pop().expect("non-root element was checked");
                append_child(
                    stack.last_mut().expect("document root is always present"),
                    completed,
                );
            }
        }
    }

    while stack.len() > 1 {
        let node = stack.pop().expect("non-root element was checked");
        let tag = match &node {
            Node::Element { tag, .. } => tag.clone(),
            Node::Document { .. } | Node::Text(_) => unreachable!("only elements are pushed"),
        };
        return Err(ParseError::UnclosedElement(tag));
    }

    Ok(stack.pop().expect("document root is always present"))
}

fn append_child(parent: &mut Node, child: Node) {
    match parent {
        Node::Document { children } | Node::Element { children, .. } => children.push(child),
        Node::Text(_) => unreachable!("text nodes cannot contain children"),
    }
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
    fn parses_nested_elements_and_text_through_tokenizer() {
        let document = parse_fragment("<main><h1>Luo</h1><p>Engine</p></main>").unwrap();
        assert_eq!(document.text_content(), "LuoEngine");
        assert!(document.find_first("h1").is_some());
    }

    #[test]
    fn parses_attributes_and_void_elements() {
        let document =
            parse_fragment(r#"<img src="logo.png"><p class=lead>Ready</p>"#).unwrap();
        let image = document.find_first("img").unwrap();
        assert_eq!(image.attribute("src"), Some("logo.png"));
        assert_eq!(document.text_content(), "Ready");
    }

    #[test]
    fn retains_slashes_inside_unquoted_attribute_values() {
        let document =
            parse_fragment("<a href=https://example.test/path>link</a>").unwrap();
        assert_eq!(
            document.find_first("a").unwrap().attribute("href"),
            Some("https://example.test/path")
        );
    }

    #[test]
    fn ignores_comments_and_doctypes() {
        let document = parse_fragment("<!doctype html>A<!-- ignored -->B").unwrap();
        assert_eq!(document.text_content(), "AB");
    }

    #[test]
    fn rejects_mismatched_closing_tags() {
        assert_eq!(
            parse_fragment("<div></span>"),
            Err(ParseError::UnexpectedClosingTag("span".into()))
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

    #[test]
    fn rejects_unterminated_comments() {
        assert!(matches!(
            parse_fragment("<!-- unfinished"),
            Err(ParseError::Tokenize(TokenizeError::UnterminatedComment))
        ));
    }
}
