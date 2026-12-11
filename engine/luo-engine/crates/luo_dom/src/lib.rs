//! DOM tree and limited fragment parser for Luo Engine.
//!
//! This crate is an experimental foundation, not an HTML5 implementation.
//! It must not be used to render untrusted production web content.

pub mod tokenizer;

pub use tokenizer::{tokenize, Token, TokenizeError};

use std::fmt;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Node {
    Document {
        children: Vec<Node>,
    },
    Element {
        tag: String,
        attributes: Vec<(String, String)>,
        children: Vec<Node>,
    },
    Text(String),
}

impl Node {
    /// Extract normalized text suitable for indexing. Executable and non-visible
    /// containers are deliberately omitted; this method never interprets or runs code.
    pub fn searchable_text(&self) -> String {
        let mut parts = Vec::new();
        collect_searchable_text(self, &mut parts);
        let mut output = String::new();
        for part in parts {
            for word in part.split_whitespace() {
                let extra = word.len() + usize::from(!output.is_empty());
                if output.len().saturating_add(extra) > MAX_EXTRACTED_TEXT_BYTES {
                    return output;
                }
                if !output.is_empty() {
                    output.push(' ');
                }
                output.push_str(word);
            }
        }
        output
    }

    /// Return raw href values from links. Values are untrusted and MUST be
    /// resolved against the final document URL and passed through crawler URL
    /// and DNS policy before any network request.
    pub fn link_targets(&self) -> Vec<String> {
        let mut links = Vec::new();
        collect_link_targets(self, &mut links);
        links
    }

    /// Extract bounded document metadata. Canonical URLs are raw untrusted
    /// candidates; callers must resolve and validate them in the crawler.
    pub fn document_metadata(&self) -> DocumentMetadata {
        let html = self.find_first("html");
        let head = self.find_first("head");
        let title_node = head
            .and_then(|node| node.find_first("title"))
            .or_else(|| self.find_first("title"));
        let title =
            title_node.and_then(|node| bounded_normalized_text(node, MAX_METADATA_TITLE_BYTES));
        let description = find_meta_description(self)
            .and_then(|value| bounded_attribute(value, MAX_METADATA_DESCRIPTION_BYTES));
        let language = html
            .and_then(|node| node.attribute("lang"))
            .and_then(|value| bounded_attribute(value, MAX_METADATA_LANGUAGE_BYTES));
        let canonical_url = find_canonical_link(self)
            .and_then(|value| bounded_attribute(value, MAX_METADATA_CANONICAL_BYTES));
        DocumentMetadata {
            title,
            description,
            language,
            canonical_url,
        }
    }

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
            Self::Document { children } => children.iter().find_map(|child| child.find_first(name)),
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

    pub fn append_child(&mut self, child: Node) -> Result<(), DomMutationError> {
        match self {
            Self::Document { children } | Self::Element { children, .. } => {
                children.push(child);
                Ok(())
            }
            Self::Text(_) => Err(DomMutationError::CannotHaveChildren),
        }
    }

    pub fn remove_child(&mut self, index: usize) -> Option<Node> {
        match self {
            Self::Document { children } | Self::Element { children, .. }
                if index < children.len() =>
            {
                Some(children.remove(index))
            }
            Self::Document { .. } | Self::Element { .. } | Self::Text(_) => None,
        }
    }

    pub fn set_attribute(
        &mut self,
        name: impl Into<String>,
        value: impl Into<String>,
    ) -> Result<(), DomMutationError> {
        match self {
            Self::Element { attributes, .. } => {
                let name = name.into().to_ascii_lowercase();
                let value = value.into();
                if let Some((_, existing_value)) = attributes
                    .iter_mut()
                    .find(|(attribute_name, _)| attribute_name == &name)
                {
                    *existing_value = value;
                } else {
                    attributes.push((name, value));
                }
                Ok(())
            }
            Self::Document { .. } | Self::Text(_) => Err(DomMutationError::NotElement),
        }
    }

    pub fn remove_attribute(&mut self, name: &str) -> Result<bool, DomMutationError> {
        match self {
            Self::Element { attributes, .. } => {
                if let Some(index) = attributes
                    .iter()
                    .position(|(attribute_name, _)| attribute_name == name)
                {
                    attributes.remove(index);
                    Ok(true)
                } else {
                    Ok(false)
                }
            }
            Self::Document { .. } | Self::Text(_) => Err(DomMutationError::NotElement),
        }
    }
}

/// Bounded metadata extracted from the experimental DOM tree.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct DocumentMetadata {
    pub title: Option<String>,
    pub description: Option<String>,
    pub language: Option<String>,
    /// Raw canonical href candidate; never safe to fetch without crawler validation.
    pub canonical_url: Option<String>,
}

const MAX_METADATA_TITLE_BYTES: usize = 512;
const MAX_METADATA_DESCRIPTION_BYTES: usize = 4 * 1024;
const MAX_METADATA_LANGUAGE_BYTES: usize = 64;
const MAX_METADATA_CANONICAL_BYTES: usize = 8 * 1024;

fn bounded_attribute(value: &str, limit: usize) -> Option<String> {
    let value = value.trim();
    if value.is_empty() || value.len() > limit || value.chars().any(char::is_control) {
        None
    } else {
        Some(value.to_owned())
    }
}

fn bounded_normalized_text(node: &Node, limit: usize) -> Option<String> {
    let raw = node.text_content();
    let mut output = String::new();
    for word in raw.split_whitespace() {
        let extra = word.len() + usize::from(!output.is_empty());
        if output.len().saturating_add(extra) > limit {
            return None;
        }
        if !output.is_empty() {
            output.push(' ');
        }
        output.push_str(word);
    }
    if output.is_empty() {
        None
    } else {
        Some(output)
    }
}

fn find_meta_description(node: &Node) -> Option<&str> {
    match node {
        Node::Element {
            tag,
            attributes,
            children,
        } => {
            if tag == "meta" {
                let name = attributes
                    .iter()
                    .find(|(key, _)| key == "name")
                    .map(|(_, v)| v);
                let content = attributes
                    .iter()
                    .find(|(key, _)| key == "content")
                    .map(|(_, v)| v);
                if name.is_some_and(|v| v.eq_ignore_ascii_case("description")) {
                    if let Some(value) = content {
                        return Some(value);
                    }
                }
            }
            children.iter().find_map(find_meta_description)
        }
        Node::Document { children } => children.iter().find_map(find_meta_description),
        Node::Text(_) => None,
    }
}

fn find_canonical_link(node: &Node) -> Option<&str> {
    match node {
        Node::Element {
            tag,
            attributes,
            children,
        } => {
            if tag == "link" {
                let rel = attributes
                    .iter()
                    .find(|(key, _)| key == "rel")
                    .map(|(_, v)| v);
                let href = attributes
                    .iter()
                    .find(|(key, _)| key == "href")
                    .map(|(_, v)| v);
                if rel.is_some_and(|v| {
                    v.split_ascii_whitespace()
                        .any(|token| token.eq_ignore_ascii_case("canonical"))
                }) {
                    if let Some(value) = href {
                        return Some(value);
                    }
                }
            }
            children.iter().find_map(find_canonical_link)
        }
        Node::Document { children } => children.iter().find_map(find_canonical_link),
        Node::Text(_) => None,
    }
}

const MAX_EXTRACTED_TEXT_BYTES: usize = 2 * 1024 * 1024;
const MAX_EXTRACTED_LINKS: usize = 10_000;
const MAX_EXTRACTED_LINK_BYTES: usize = 8_192;

fn collect_searchable_text<'a>(node: &'a Node, output: &mut Vec<&'a str>) {
    match node {
        Node::Text(value) => output.push(value),
        Node::Document { children } => {
            for child in children {
                collect_searchable_text(child, output);
            }
        }
        Node::Element { tag, children, .. } => {
            if matches!(tag.as_str(), "script" | "style" | "noscript" | "template") {
                return;
            }
            for child in children {
                collect_searchable_text(child, output);
            }
        }
    }
}

fn collect_link_targets(node: &Node, output: &mut Vec<String>) {
    if output.len() >= MAX_EXTRACTED_LINKS {
        return;
    }
    match node {
        Node::Text(_) => {}
        Node::Document { children } => {
            for child in children {
                if output.len() >= MAX_EXTRACTED_LINKS {
                    break;
                }
                collect_link_targets(child, output);
            }
        }
        Node::Element {
            tag,
            attributes,
            children,
        } => {
            if matches!(tag.as_str(), "a" | "area") {
                if let Some((_, href)) = attributes.iter().find(|(name, _)| name == "href") {
                    if !href.is_empty()
                        && href.len() <= MAX_EXTRACTED_LINK_BYTES
                        && !href.chars().any(char::is_control)
                        && output.len() < MAX_EXTRACTED_LINKS
                    {
                        output.push(href.clone());
                    }
                }
            }
            for child in children {
                if output.len() >= MAX_EXTRACTED_LINKS {
                    break;
                }
                collect_link_targets(child, output);
            }
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DomMutationError {
    CannotHaveChildren,
    NotElement,
}

impl fmt::Display for DomMutationError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::CannotHaveChildren => write!(f, "text nodes cannot have children"),
            Self::NotElement => write!(f, "operation requires an element node"),
        }
    }
}

impl std::error::Error for DomMutationError {}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ParseError {
    Tokenize(TokenizeError),
    UnexpectedClosingTag(String),
    UnclosedElement(String),
    NestingLimitExceeded,
}

const MAX_DOM_NESTING_DEPTH: usize = 512;

impl fmt::Display for ParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Tokenize(error) => write!(f, "tokenization failed: {error}"),
            Self::UnexpectedClosingTag(tag) => write!(f, "unexpected closing tag: {tag}"),
            Self::UnclosedElement(tag) => write!(f, "unclosed element: {tag}"),
            Self::NestingLimitExceeded => {
                write!(f, "HTML nesting exceeds the configured depth limit")
            }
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
/// Comments and doctypes are currently discarded. This limited tree builder
/// implements a small set of implied end-tag rules, but it is not the HTML
/// Living Standard tree builder and does not implement insertion modes.
pub fn parse_fragment(input: &str) -> Result<Node, ParseError> {
    let tokens = tokenize(input)?;
    let mut stack = vec![Node::Document {
        children: Vec::new(),
    }];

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
                close_implied_elements(&mut stack, &name);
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
                    if stack.len() > MAX_DOM_NESTING_DEPTH {
                        return Err(ParseError::NestingLimitExceeded);
                    }
                    stack.push(element);
                }
            }
            Token::EndTag { name } => {
                match name.as_str() {
                    "ul" | "ol" => close_list_item_for_container(&mut stack, &name),
                    "dl" => {
                        close_open_element(&mut stack, "dt");
                        close_open_element(&mut stack, "dd");
                    }
                    "select" => {
                        close_open_element(&mut stack, "option");
                        close_open_element(&mut stack, "optgroup");
                    }
                    _ => {}
                }

                if matches!(
                    name.as_str(),
                    "p" | "li" | "dt" | "dd" | "option" | "optgroup"
                ) || is_heading(&name)
                {
                    if has_open_element(&stack, &name) {
                        close_open_element(&mut stack, &name);
                    } else if name == "p" {
                        append_child(
                            stack.last_mut().expect("document root is always present"),
                            Node::Element {
                                tag: "p".into(),
                                attributes: Vec::new(),
                                children: Vec::new(),
                            },
                        );
                    }
                    continue;
                }

                // A matching ancestor closes any still-open descendants as part of
                // this deliberately limited error-recovery rule. Unmatched end tags
                // are ignored instead of aborting the entire fragment parse.
                if has_open_element(&stack, &name) {
                    close_open_element(&mut stack, &name);
                }
            }
        }
    }

    // HTML parsing closes remaining open elements at end-of-file.
    while stack.len() > 1 {
        let completed = stack.pop().expect("non-root element was checked");
        append_child(
            stack.last_mut().expect("document root is always present"),
            completed,
        );
    }

    Ok(stack.pop().expect("document root is always present"))
}

fn close_implied_elements(stack: &mut Vec<Node>, incoming_tag: &str) {
    if incoming_tag == "li" {
        close_list_item_in_scope(stack);
    }
    if matches!(incoming_tag, "dt" | "dd") {
        close_open_element(stack, "dt");
        close_open_element(stack, "dd");
    }
    if incoming_tag == "option" {
        close_open_element(stack, "option");
    }
    if incoming_tag == "optgroup" {
        close_open_element(stack, "option");
        close_open_element(stack, "optgroup");
    }
    if is_heading(incoming_tag) {
        for heading in ["h1", "h2", "h3", "h4", "h5", "h6"] {
            close_open_element(stack, heading);
        }
    }
    if incoming_tag == "p" || closes_paragraph(incoming_tag) {
        close_open_element(stack, "p");
    }
}

fn close_list_item_for_container(stack: &mut Vec<Node>, container: &str) {
    let Some(container_index) = stack
        .iter()
        .rposition(|node| matches!(node, Node::Element { tag, .. } if tag == container))
    else {
        return;
    };
    let has_item_inside_container = stack[container_index + 1..]
        .iter()
        .any(|node| matches!(node, Node::Element { tag, .. } if tag == "li"));
    if has_item_inside_container {
        close_open_element(stack, "li");
    }
}

fn close_list_item_in_scope(stack: &mut Vec<Node>) {
    let Some(index) = stack
        .iter()
        .rposition(|node| matches!(node, Node::Element { tag, .. } if tag == "li"))
    else {
        return;
    };

    let has_nested_list_boundary = stack[index + 1..]
        .iter()
        .any(|node| matches!(node, Node::Element { tag, .. } if tag == "ul" || tag == "ol"));
    if !has_nested_list_boundary {
        close_open_element(stack, "li");
    }
}

fn closes_paragraph(tag: &str) -> bool {
    matches!(
        tag,
        "address"
            | "article"
            | "aside"
            | "blockquote"
            | "details"
            | "dialog"
            | "div"
            | "dl"
            | "fieldset"
            | "figcaption"
            | "figure"
            | "footer"
            | "form"
            | "h1"
            | "h2"
            | "h3"
            | "h4"
            | "h5"
            | "h6"
            | "header"
            | "hgroup"
            | "hr"
            | "main"
            | "menu"
            | "nav"
            | "ol"
            | "p"
            | "pre"
            | "section"
            | "table"
            | "ul"
    )
}

fn is_heading(tag: &str) -> bool {
    matches!(tag, "h1" | "h2" | "h3" | "h4" | "h5" | "h6")
}

fn has_open_element(stack: &[Node], name: &str) -> bool {
    stack
        .iter()
        .any(|node| matches!(node, Node::Element { tag, .. } if tag == name))
}

fn close_open_element(stack: &mut Vec<Node>, name: &str) {
    let Some(index) = stack
        .iter()
        .rposition(|node| matches!(node, Node::Element { tag, .. } if tag == name))
    else {
        return;
    };

    while stack.len() > index {
        let completed = stack.pop().expect("stack index was checked");
        append_child(
            stack.last_mut().expect("document root is always present"),
            completed,
        );
    }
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
        "area"
            | "base"
            | "br"
            | "col"
            | "embed"
            | "hr"
            | "img"
            | "input"
            | "link"
            | "meta"
            | "param"
            | "source"
            | "track"
            | "wbr"
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn searchable_text_excludes_script_style_noscript_and_template_content() {
        let document = parse_fragment(
            "<main><h1> Luo </h1><script>secret()</script><style>.x{}</style><noscript>fallback</noscript><template>hidden</template><p>Engine</p></main>"
        ).unwrap();
        assert_eq!(document.searchable_text(), "Luo Engine");
        assert!(document.text_content().contains("secret()"));
    }

    #[test]
    fn link_extraction_returns_bounded_untrusted_href_values() {
        let document = parse_fragment(
            "<main><a href=\"/relative\">one</a><area href=\"https://example.com/x\"><a href=\"javascript:alert(1)\">bad scheme</a><a href=\"bad\nvalue\">bad control</a><div href=\"/not-a-link\">no</div></main>"
        ).unwrap();
        assert_eq!(
            document.link_targets(),
            vec![
                "/relative".to_owned(),
                "https://example.com/x".to_owned(),
                "javascript:alert(1)".to_owned()
            ]
        );
    }

    #[test]
    fn searchable_text_output_is_capped_without_splitting_utf8() {
        let content = "界 ".repeat((MAX_EXTRACTED_TEXT_BYTES / 4) + 10);
        let input = format!("<p>{content}</p>");
        let document = parse_fragment(&input).unwrap();
        let extracted = document.searchable_text();
        assert!(extracted.len() <= MAX_EXTRACTED_TEXT_BYTES);
        assert!(extracted.is_char_boundary(extracted.len()));
    }

    #[test]
    fn link_extraction_enforces_count_and_value_size_limits() {
        let long_value = "x".repeat(MAX_EXTRACTED_LINK_BYTES + 1);
        let mut input = format!("<a href=\"{long_value}\">long</a>");
        for _ in 0..=MAX_EXTRACTED_LINKS {
            input.push_str("<a href=\"/ok\">link</a>");
        }
        let document = parse_fragment(&input).unwrap();
        let links = document.link_targets();
        assert_eq!(links.len(), MAX_EXTRACTED_LINKS);
        assert!(links.iter().all(|link| link == "/ok"));
    }

    #[test]
    fn extracts_bounded_document_metadata_and_raw_canonical_candidate() {
        let document = parse_fragment(
            r#"<html lang="en-US"><head><title>  Luo &amp; Engine </title><meta name="description" content="A first-party browser engine"><link rel="alternate" href="/feed"><link rel="stylesheet" href="/style.css"><link rel="canonical" href="https://example.test/page"></head><body><title>fallback title</title></body></html>"#
        ).unwrap();
        assert_eq!(
            document.document_metadata(),
            DocumentMetadata {
                title: Some("Luo & Engine".into()),
                description: Some("A first-party browser engine".into()),
                language: Some("en-US".into()),
                canonical_url: Some("https://example.test/page".into()),
            }
        );
    }

    #[test]
    fn metadata_rejects_empty_control_and_over_limit_values() {
        let long_title = "x".repeat(MAX_METADATA_TITLE_BYTES + 1);
        let long_description = "d".repeat(MAX_METADATA_DESCRIPTION_BYTES + 1);
        let document = parse_fragment(&format!(
            r#"<html lang="en&#10;US"><head><title>{long_title}</title><meta name="description" content="{long_description}"><link rel="canonical" href="&#10;"></head></html>"#
        )).unwrap();
        let metadata = document.document_metadata();
        assert_eq!(metadata.title, None);
        assert_eq!(metadata.description, None);
        assert_eq!(metadata.language, None);
        assert_eq!(metadata.canonical_url, None);
    }

    #[test]
    fn metadata_uses_first_matching_candidate_and_title_fallback() {
        let document = parse_fragment(
            r#"<title>Fallback title</title><meta name="description" content="first"><meta name="description" content="second"><link rel="canonical alternate" href="/first"><link rel="canonical" href="/second">"#
        ).unwrap();
        let metadata = document.document_metadata();
        assert_eq!(metadata.title.as_deref(), Some("Fallback title"));
        assert_eq!(metadata.description.as_deref(), Some("first"));
        assert_eq!(metadata.canonical_url.as_deref(), Some("/first"));
    }

    #[test]
    fn parses_nested_elements_and_text_through_tokenizer() {
        let document = parse_fragment("<main><h1>Luo</h1><p>Engine</p></main>").unwrap();
        assert_eq!(document.text_content(), "LuoEngine");
        assert!(document.find_first("h1").is_some());
    }

    #[test]
    fn parses_attributes_and_void_elements() {
        let document = parse_fragment(r#"<img src="logo.png"><p class=lead>Ready</p>"#).unwrap();
        let image = document.find_first("img").unwrap();
        assert_eq!(image.attribute("src"), Some("logo.png"));
        assert_eq!(document.text_content(), "Ready");
    }

    #[test]
    fn retains_slashes_inside_unquoted_attribute_values() {
        let document = parse_fragment("<a href=https://example.test/path>link</a>").unwrap();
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
    fn rejects_nesting_over_configured_limit() {
        let input =
            "<x>".repeat(MAX_DOM_NESTING_DEPTH + 1) + &"</x>".repeat(MAX_DOM_NESTING_DEPTH + 1);
        assert_eq!(
            parse_fragment(&input),
            Err(ParseError::NestingLimitExceeded)
        );
    }

    #[test]
    fn implicitly_closes_paragraph_before_block_elements() {
        let document = parse_fragment("<p>one<div>two</div>three").unwrap();
        assert_eq!(document.text_content(), "onetwothree");
        let children = document.children();
        assert_eq!(children.len(), 3);
        assert!(matches!(&children[0], Node::Element { tag, .. } if tag == "p"));
        assert!(matches!(&children[1], Node::Element { tag, .. } if tag == "div"));
        assert!(matches!(&children[2], Node::Text(value) if value == "three"));
    }

    #[test]
    fn implicitly_closes_previous_list_item() {
        let document = parse_fragment("<ul><li>one<li>two</ul>").unwrap();
        let list = document.find_first("ul").unwrap();
        assert_eq!(list.children().len(), 2);
        assert_eq!(list.text_content(), "onetwo");
    }

    #[test]
    fn preserves_nested_list_items_when_opening_inner_list_item() {
        let document = parse_fragment("<ul><li>outer<ul><li>inner</li></ul></li></ul>").unwrap();
        let outer_list = document.find_first("ul").unwrap();
        let outer_item = outer_list.children().first().unwrap();
        assert_eq!(outer_item.text_content(), "outerinner");
        let inner_list = outer_item.find_first("ul").unwrap();
        assert_eq!(inner_list.children().len(), 1);
        assert_eq!(inner_list.children()[0].text_content(), "inner");
    }

    #[test]
    fn implicitly_closes_previous_heading() {
        let document = parse_fragment("<h1>one<h2>two</h2>").unwrap();
        assert_eq!(document.children().len(), 2);
        assert_eq!(document.children()[0].text_content(), "one");
        assert_eq!(document.children()[1].text_content(), "two");
    }

    #[test]
    fn stray_paragraph_end_tag_creates_empty_paragraph() {
        let document = parse_fragment("</p>").unwrap();
        assert!(matches!(
            document.children().first(),
            Some(Node::Element { tag, children, .. }) if tag == "p" && children.is_empty()
        ));
    }

    #[test]
    fn recovers_misnested_closing_tags_by_closing_open_ancestor() {
        let document = parse_fragment("<div><strong>text</div>tail").unwrap();
        assert_eq!(document.children().len(), 2);
        assert_eq!(document.children()[0].text_content(), "text");
        assert_eq!(document.children()[1], Node::Text("tail".into()));
        assert!(document.find_first("strong").is_some());
    }

    #[test]
    fn ignores_stray_end_tags_without_aborting_fragment_parse() {
        let document = parse_fragment("<div>before</span>after</div>").unwrap();
        assert_eq!(document.text_content(), "beforeafter");
        assert!(document.find_first("div").is_some());
    }

    #[test]
    fn closes_remaining_open_elements_at_end_of_file() {
        let document = parse_fragment("<section><p><strong>text").unwrap();
        assert_eq!(document.text_content(), "text");
        assert!(document.find_first("section").is_some());
        assert!(document.find_first("strong").is_some());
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

    #[test]
    fn supports_dom_child_mutation() {
        let mut root = Node::Document {
            children: Vec::new(),
        };
        root.append_child(Node::Element {
            tag: "main".into(),
            attributes: Vec::new(),
            children: Vec::new(),
        })
        .unwrap();
        assert_eq!(root.children().len(), 1);
        assert!(matches!(root.remove_child(0), Some(Node::Element { .. })));
        assert!(root.children().is_empty());
    }

    #[test]
    fn supports_element_attribute_mutation() {
        let mut element = Node::Element {
            tag: "div".into(),
            attributes: Vec::new(),
            children: Vec::new(),
        };
        element.set_attribute("CLASS", "first").unwrap();
        element.set_attribute("class", "updated").unwrap();
        assert_eq!(element.attribute("class"), Some("updated"));
        assert!(element.remove_attribute("class").unwrap());
        assert_eq!(element.attribute("class"), None);
    }

    #[test]
    fn rejects_invalid_dom_mutations() {
        let mut text = Node::Text("hello".into());
        assert_eq!(
            text.append_child(Node::Text("child".into())),
            Err(DomMutationError::CannotHaveChildren)
        );
        assert_eq!(
            text.set_attribute("id", "x"),
            Err(DomMutationError::NotElement)
        );
    }
}
