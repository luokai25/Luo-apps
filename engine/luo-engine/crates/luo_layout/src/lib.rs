//! Experimental CSS layout foundation for Luo Engine.
//!
//! Implements a bounded block-flow layout pass and approximate text wrapping.
//! It is not a complete CSS 2.1/Display specification implementation: margin
//! collapsing, floats, positioning, tables, flex/grid, font shaping, bidi, and
//! browser-grade inline formatting are intentionally not implemented.

use luo_css::{resolve_length, ComputedStyle, LengthContext, LengthResolution, Token, TokenKind};
use luo_dom::Node;
use std::fmt;

const MAX_LAYOUT_NODES: usize = 100_000;
const MAX_LAYOUT_DEPTH: usize = 512;
const DEFAULT_FONT_SIZE: f64 = 16.0;
const DEFAULT_LINE_HEIGHT: f64 = 1.2;
const APPROX_GLYPH_WIDTH: f64 = 0.5;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Size {
    pub width: f64,
    pub height: f64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Point {
    pub x: f64,
    pub y: f64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Rect {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Edges {
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
    pub left: f64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LayoutNodeKind {
    Document,
    Element(String),
}

#[derive(Debug, Clone, PartialEq)]
pub struct LayoutNode {
    pub kind: LayoutNodeKind,
    pub style: ComputedStyle,
    pub text: Option<String>,
    pub children: Vec<LayoutNode>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LayoutBuildError {
    TooManyNodes { max: usize },
    DepthExceeded { max: usize },
}

impl fmt::Display for LayoutBuildError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TooManyNodes { max } => write!(f, "layout tree node limit exceeded ({max})"),
            Self::DepthExceeded { max } => write!(f, "layout tree depth limit exceeded ({max})"),
        }
    }
}

impl std::error::Error for LayoutBuildError {}

/// Builds a layout tree and computes each node's style in preorder.
/// The callback receives the DOM node and its parent's computed style.
pub fn build_layout_tree<F>(root: &Node, mut style_for: F) -> Result<LayoutNode, LayoutBuildError>
where
    F: FnMut(&Node, Option<&ComputedStyle>) -> ComputedStyle,
{
    let mut count = 0usize;
    build_node(root, None, 0, &mut count, &mut style_for)
}

fn build_node<F>(
    node: &Node,
    parent_style: Option<&ComputedStyle>,
    depth: usize,
    count: &mut usize,
    style_for: &mut F,
) -> Result<LayoutNode, LayoutBuildError>
where
    F: FnMut(&Node, Option<&ComputedStyle>) -> ComputedStyle,
{
    if depth > MAX_LAYOUT_DEPTH {
        return Err(LayoutBuildError::DepthExceeded {
            max: MAX_LAYOUT_DEPTH,
        });
    }
    *count = count.saturating_add(1);
    if *count > MAX_LAYOUT_NODES {
        return Err(LayoutBuildError::TooManyNodes {
            max: MAX_LAYOUT_NODES,
        });
    }

    let style = style_for(node, parent_style);
    match node {
        Node::Document { children } => {
            let mut layout_children = Vec::with_capacity(children.len());
            for child in children {
                layout_children.push(build_node(
                    child,
                    Some(&style),
                    depth + 1,
                    count,
                    style_for,
                )?);
            }
            Ok(LayoutNode {
                kind: LayoutNodeKind::Document,
                style,
                text: None,
                children: layout_children,
            })
        }
        Node::Element { tag, children, .. } => {
            let mut layout_children = Vec::with_capacity(children.len());
            for child in children {
                layout_children.push(build_node(
                    child,
                    Some(&style),
                    depth + 1,
                    count,
                    style_for,
                )?);
            }
            Ok(LayoutNode {
                kind: LayoutNodeKind::Element(tag.clone()),
                style,
                text: None,
                children: layout_children,
            })
        }
        Node::Text(value) => Ok(LayoutNode {
            kind: LayoutNodeKind::Element("#text".into()),
            style,
            text: Some(value.clone()),
            children: Vec::new(),
        }),
    }
}

/// Builds a layout tree directly from the DOM and its computed CSS styles.
pub fn build_styled_layout_tree(
    styled_root: &luo_css::StyledNode<'_>,
) -> Result<LayoutNode, LayoutBuildError> {
    fn build(
        styled: &luo_css::StyledNode<'_>,
        depth: usize,
        count: &mut usize,
    ) -> Result<LayoutNode, LayoutBuildError> {
        if depth > MAX_LAYOUT_DEPTH {
            return Err(LayoutBuildError::DepthExceeded {
                max: MAX_LAYOUT_DEPTH,
            });
        }
        *count = count.saturating_add(1);
        if *count > MAX_LAYOUT_NODES {
            return Err(LayoutBuildError::TooManyNodes {
                max: MAX_LAYOUT_NODES,
            });
        }

        let (kind, text) = match styled.node {
            Node::Document { .. } => (LayoutNodeKind::Document, None),
            Node::Element { tag, .. } => (LayoutNodeKind::Element(tag.clone()), None),
            Node::Text(value) => (LayoutNodeKind::Element("#text".into()), Some(value.clone())),
        };
        let mut children = Vec::with_capacity(styled.children.len());
        for child in &styled.children {
            children.push(build(child, depth + 1, count)?);
        }
        Ok(LayoutNode {
            kind,
            style: styled.style.clone(),
            text,
            children,
        })
    }

    let mut count = 0;
    build(styled_root, 0, &mut count)
}

#[derive(Debug, Clone, PartialEq)]
pub struct TextLine {
    pub text: String,
    /// Coordinates are relative to the containing block's content origin.
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct LayoutBox {
    pub kind: LayoutNodeKind,
    /// Border-box rectangle in document coordinates.
    pub rect: Rect,
    pub content_size: Size,
    pub margin: Edges,
    pub padding: Edges,
    pub border: Edges,
    pub text_lines: Vec<TextLine>,
    pub children: Vec<LayoutBox>,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct LayoutViewport {
    pub width: f64,
    pub height: f64,
    pub root_font_size: f64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LayoutError {
    InvalidViewport,
    InvalidGeometry,
    DepthExceeded { max: usize },
}

impl fmt::Display for LayoutError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidViewport => write!(
                f,
                "layout viewport dimensions must be finite and non-negative"
            ),
            Self::InvalidGeometry => write!(f, "computed layout geometry is not finite"),
            Self::DepthExceeded { max } => write!(f, "layout pass depth limit exceeded ({max})"),
        }
    }
}

impl std::error::Error for LayoutError {}

#[derive(Debug, Clone, Copy)]
struct FlowResult {
    height: f64,
}

struct LayoutPass {
    viewport: LayoutViewport,
    visited: usize,
}

impl LayoutPass {
    fn context(&self, font_size: f64) -> LengthContext {
        LengthContext {
            font_size_px: font_size,
            root_font_size_px: self.viewport.root_font_size,
            viewport_width_px: self.viewport.width,
            viewport_height_px: self.viewport.height,
        }
    }

    fn layout_node(
        &mut self,
        node: &LayoutNode,
        x: f64,
        y: f64,
        containing_width: f64,
        containing_height: Option<f64>,
        depth: usize,
    ) -> Result<(LayoutBox, FlowResult), LayoutError> {
        if depth > MAX_LAYOUT_DEPTH {
            return Err(LayoutError::DepthExceeded {
                max: MAX_LAYOUT_DEPTH,
            });
        }
        self.visited = self.visited.saturating_add(1);
        if self.visited > MAX_LAYOUT_NODES {
            return Err(LayoutError::InvalidGeometry);
        }

        if is_display_none(&node.style) {
            return Ok((
                empty_box(node.kind.clone(), x, y),
                FlowResult { height: 0.0 },
            ));
        }

        let font_size = style_length(
            &node.style,
            "font-size",
            DEFAULT_FONT_SIZE,
            containing_width,
            self.context(DEFAULT_FONT_SIZE),
        )
        .unwrap_or(DEFAULT_FONT_SIZE)
        .max(0.0);
        let line_height = style_length(
            &node.style,
            "line-height",
            font_size * DEFAULT_LINE_HEIGHT,
            containing_width,
            self.context(font_size),
        )
        .unwrap_or(font_size * DEFAULT_LINE_HEIGHT)
        .max(0.0);

        if let Some(text) = &node.text {
            let lines = wrap_text(text, containing_width.max(0.0), font_size, line_height);
            let content_height = lines.len() as f64 * line_height;
            let width = lines.iter().map(|line| line.width).fold(0.0, f64::max);
            let rect = Rect {
                x,
                y,
                width,
                height: content_height,
            };
            return Ok((
                LayoutBox {
                    kind: node.kind.clone(),
                    rect,
                    content_size: Size {
                        width,
                        height: content_height,
                    },
                    margin: Edges::default(),
                    padding: Edges::default(),
                    border: Edges::default(),
                    text_lines: lines,
                    children: Vec::new(),
                },
                FlowResult {
                    height: content_height,
                },
            ));
        }

        let is_root = matches!(node.kind, LayoutNodeKind::Document);
        let display = display_for(node);
        let margin = if is_root {
            Edges::default()
        } else {
            read_edges(
                &node.style,
                "margin",
                containing_width,
                self.context(font_size),
            )
        };
        let padding = read_edges(
            &node.style,
            "padding",
            containing_width,
            self.context(font_size),
        );
        let border = read_border_edges(&node.style, containing_width, self.context(font_size));
        let vertical_extras =
            margin.top + margin.bottom + padding.top + padding.bottom + border.top + border.bottom;

        let box_sizing_border =
            ident_value(&node.style, "box-sizing").as_deref() == Some("border-box");
        let specified_width = length_property(
            &node.style,
            "width",
            containing_width,
            self.context(font_size),
        );
        let auto_width = (containing_width
            - margin.left
            - margin.right
            - padding.left
            - padding.right
            - border.left
            - border.right)
            .max(0.0);
        let mut content_width = match specified_width {
            Some(value) if box_sizing_border => {
                (value - padding.left - padding.right - border.left - border.right).max(0.0)
            }
            Some(value) => value.max(0.0),
            None => auto_width,
        };
        if let Some(minimum) = length_property(
            &node.style,
            "min-width",
            containing_width,
            self.context(font_size),
        ) {
            content_width = content_width.max(if box_sizing_border {
                (minimum - padding.left - padding.right - border.left - border.right).max(0.0)
            } else {
                minimum
            });
        }
        if let Some(maximum) = length_property(
            &node.style,
            "max-width",
            containing_width,
            self.context(font_size),
        ) {
            let maximum = if box_sizing_border {
                (maximum - padding.left - padding.right - border.left - border.right).max(0.0)
            } else {
                maximum
            };
            content_width = content_width.min(maximum.max(0.0));
        }
        if !content_width.is_finite() || !vertical_extras.is_finite() {
            return Err(LayoutError::InvalidGeometry);
        }

        let content_x = x + margin.left + border.left + padding.left;
        let border_box_x = x + margin.left;
        let mut cursor_y = y + margin.top + border.top + padding.top;
        let mut child_boxes = Vec::new();
        let mut text_buffer = String::new();
        let mut text_lines = Vec::new();

        for child in &node.children {
            if is_display_none(&child.style) {
                continue;
            }
            if is_block_level(child) {
                if !text_buffer.trim().is_empty() {
                    let mut lines = wrap_text(&text_buffer, content_width, font_size, line_height);
                    for line in &mut lines {
                        line.x += content_x - x;
                        line.y += cursor_y - y;
                    }
                    cursor_y += lines.len() as f64 * line_height;
                    text_lines.extend(lines);
                }
                text_buffer.clear();

                let (child_box, flow) =
                    self.layout_node(child, content_x, cursor_y, content_width, None, depth + 1)?;
                cursor_y += flow.height;
                child_boxes.push(child_box);
            } else if let Some(text) = &child.text {
                text_buffer.push_str(text);
            } else {
                text_buffer.push_str(&collect_inline_text(child));
            }
        }

        if !text_buffer.trim().is_empty() {
            let mut lines = wrap_text(&text_buffer, content_width, font_size, line_height);
            for line in &mut lines {
                line.x += content_x - x;
                line.y += cursor_y - y;
            }
            cursor_y += lines.len() as f64 * line_height;
            text_lines.extend(lines);
        }

        let content_height_auto = (cursor_y - (y + margin.top + border.top + padding.top)).max(0.0);
        let specified_height = length_property_with_basis(
            &node.style,
            "height",
            containing_height,
            self.context(font_size),
        )
        .map(|height| {
            if box_sizing_border {
                (height - padding.top - padding.bottom - border.top - border.bottom).max(0.0)
            } else {
                height
            }
        });
        let mut content_height = specified_height.unwrap_or(content_height_auto);
        if let Some(minimum) = length_property_with_basis(
            &node.style,
            "min-height",
            containing_height,
            self.context(font_size),
        ) {
            content_height = content_height.max(if box_sizing_border {
                (minimum - padding.top - padding.bottom - border.top - border.bottom).max(0.0)
            } else {
                minimum
            });
        }
        if let Some(maximum) = length_property_with_basis(
            &node.style,
            "max-height",
            containing_height,
            self.context(font_size),
        ) {
            let maximum = if box_sizing_border {
                (maximum - padding.top - padding.bottom - border.top - border.bottom).max(0.0)
            } else {
                maximum
            };
            content_height = content_height.min(maximum.max(0.0));
        }
        if !content_height.is_finite() {
            return Err(LayoutError::InvalidGeometry);
        }

        let border_box_width =
            content_width + padding.left + padding.right + border.left + border.right;
        let border_box_height =
            content_height + padding.top + padding.bottom + border.top + border.bottom;
        let rect = Rect {
            x: border_box_x,
            y: y + margin.top,
            width: border_box_width,
            height: border_box_height,
        };
        let _ = display;
        let _ = containing_height;
        Ok((
            LayoutBox {
                kind: node.kind.clone(),
                rect,
                content_size: Size {
                    width: content_width,
                    height: content_height,
                },
                margin,
                padding,
                border,
                text_lines,
                children: child_boxes,
            },
            FlowResult {
                height: border_box_height + margin.top + margin.bottom,
            },
        ))
    }
}

/// Runs the initial block-flow and approximate inline text layout pass.
pub fn layout(root: &LayoutNode, viewport: LayoutViewport) -> Result<LayoutBox, LayoutError> {
    if !viewport.width.is_finite()
        || !viewport.height.is_finite()
        || !viewport.root_font_size.is_finite()
        || viewport.width < 0.0
        || viewport.height < 0.0
        || viewport.root_font_size <= 0.0
    {
        return Err(LayoutError::InvalidViewport);
    }
    let mut pass = LayoutPass {
        viewport,
        visited: 0,
    };
    let (root_box, _) =
        pass.layout_node(root, 0.0, 0.0, viewport.width, Some(viewport.height), 0)?;
    Ok(root_box)
}

fn empty_box(kind: LayoutNodeKind, x: f64, y: f64) -> LayoutBox {
    LayoutBox {
        kind,
        rect: Rect {
            x,
            y,
            width: 0.0,
            height: 0.0,
        },
        content_size: Size {
            width: 0.0,
            height: 0.0,
        },
        margin: Edges::default(),
        padding: Edges::default(),
        border: Edges::default(),
        text_lines: Vec::new(),
        children: Vec::new(),
    }
}

fn is_display_none(style: &ComputedStyle) -> bool {
    ident_value(style, "display").as_deref() == Some("none")
}

fn display_for(node: &LayoutNode) -> String {
    let display = ident_value(&node.style, "display").unwrap_or_else(|| match &node.kind {
        LayoutNodeKind::Document => "block".into(),
        LayoutNodeKind::Element(tag) if is_ua_block_element(tag) => "block".into(),
        LayoutNodeKind::Element(_) => "inline".into(),
    });
    match &node.kind {
        LayoutNodeKind::Element(tag) if is_ua_block_element(tag) && display == "inline" => {
            "block".into()
        }
        _ => display,
    }
}

fn is_block_level(node: &LayoutNode) -> bool {
    matches!(
        display_for(node).as_str(),
        "block" | "flow-root" | "list-item" | "table" | "flex" | "grid"
    )
}

fn is_ua_block_element(tag: &str) -> bool {
    matches!(
        tag.to_ascii_lowercase().as_str(),
        "html"
            | "body"
            | "div"
            | "p"
            | "section"
            | "article"
            | "header"
            | "footer"
            | "main"
            | "nav"
            | "aside"
            | "address"
            | "blockquote"
            | "pre"
            | "form"
            | "ul"
            | "ol"
            | "li"
            | "dl"
            | "dt"
            | "dd"
            | "hr"
            | "h1"
            | "h2"
            | "h3"
            | "h4"
            | "h5"
            | "h6"
            | "table"
            | "thead"
            | "tbody"
            | "tfoot"
            | "tr"
    )
}

fn collect_inline_text(node: &LayoutNode) -> String {
    if let Some(text) = &node.text {
        return text.clone();
    }
    let mut output = String::new();
    for child in &node.children {
        if is_block_level(child) || is_display_none(&child.style) {
            continue;
        }
        output.push_str(&collect_inline_text(child));
    }
    output
}

fn ident_value(style: &ComputedStyle, property: &str) -> Option<String> {
    let tokens = style.get(property)?;
    let meaningful: Vec<&Token> = tokens
        .iter()
        .filter(|token| !matches!(token.kind, TokenKind::Whitespace))
        .collect();
    match meaningful.as_slice() {
        [Token {
            kind: TokenKind::Ident(value),
            ..
        }] => Some(value.to_ascii_lowercase()),
        _ => None,
    }
}

fn length_property(
    style: &ComputedStyle,
    property: &str,
    percentage_basis: f64,
    context: LengthContext,
) -> Option<f64> {
    length_property_with_basis(style, property, Some(percentage_basis), context)
}

fn length_property_with_basis(
    style: &ComputedStyle,
    property: &str,
    percentage_basis: Option<f64>,
    context: LengthContext,
) -> Option<f64> {
    let tokens = style.get(property)?;
    match resolve_length(tokens, context) {
        LengthResolution::Pixels(value) => Some(value),
        LengthResolution::Percentage(percent) => {
            let basis = percentage_basis.filter(|value| value.is_finite())?;
            Some(basis * percent / 100.0)
        }
        LengthResolution::UnsupportedUnit(_)
        | LengthResolution::NotLength
        | LengthResolution::InvalidNumber => None,
    }
}

fn style_length(
    style: &ComputedStyle,
    property: &str,
    fallback: f64,
    basis: f64,
    context: LengthContext,
) -> Option<f64> {
    length_property(style, property, basis, context).or(Some(fallback))
}

fn read_edges(style: &ComputedStyle, prefix: &str, basis: f64, context: LengthContext) -> Edges {
    let shorthand = style
        .get(prefix)
        .and_then(|tokens| parse_edge_values(tokens, basis, context));
    let base = shorthand.unwrap_or_default();
    Edges {
        top: length_property(style, &format!("{prefix}-top"), basis, context).unwrap_or(base.top),
        right: length_property(style, &format!("{prefix}-right"), basis, context)
            .unwrap_or(base.right),
        bottom: length_property(style, &format!("{prefix}-bottom"), basis, context)
            .unwrap_or(base.bottom),
        left: length_property(style, &format!("{prefix}-left"), basis, context)
            .unwrap_or(base.left),
    }
}

fn read_border_edges(style: &ComputedStyle, basis: f64, context: LengthContext) -> Edges {
    let all = length_property(style, "border-width", basis, context).unwrap_or(0.0);
    Edges {
        top: length_property(style, "border-top-width", basis, context).unwrap_or(all),
        right: length_property(style, "border-right-width", basis, context).unwrap_or(all),
        bottom: length_property(style, "border-bottom-width", basis, context).unwrap_or(all),
        left: length_property(style, "border-left-width", basis, context).unwrap_or(all),
    }
}

fn parse_edge_values(tokens: &[Token], basis: f64, context: LengthContext) -> Option<Edges> {
    let mut values = Vec::new();
    let mut start = 0usize;
    for index in 0..=tokens.len() {
        if index == tokens.len() || matches!(tokens[index].kind, TokenKind::Whitespace) {
            if start < index {
                match resolve_length(&tokens[start..index], context) {
                    LengthResolution::Pixels(value) => values.push(value),
                    LengthResolution::Percentage(value) => values.push(basis * value / 100.0),
                    _ => return None,
                }
            }
            start = index + 1;
        }
    }
    match values.as_slice() {
        [all] => Some(Edges {
            top: *all,
            right: *all,
            bottom: *all,
            left: *all,
        }),
        [vertical, horizontal] => Some(Edges {
            top: *vertical,
            right: *horizontal,
            bottom: *vertical,
            left: *horizontal,
        }),
        [top, horizontal, bottom] => Some(Edges {
            top: *top,
            right: *horizontal,
            bottom: *bottom,
            left: *horizontal,
        }),
        [top, right, bottom, left] => Some(Edges {
            top: *top,
            right: *right,
            bottom: *bottom,
            left: *left,
        }),
        _ => None,
    }
}

fn wrap_text(text: &str, available_width: f64, font_size: f64, line_height: f64) -> Vec<TextLine> {
    let glyph_width = (font_size * APPROX_GLYPH_WIDTH).max(0.1);
    let max_chars = (available_width / glyph_width).floor().max(1.0) as usize;
    let mut lines = Vec::new();
    let mut current = String::new();

    for word in text.split_whitespace() {
        let word_len = word.chars().count();
        let current_len = current.chars().count();
        let separator = usize::from(!current.is_empty());
        if current_len + separator + word_len <= max_chars {
            if separator == 1 {
                current.push(' ');
            }
            current.push_str(word);
        } else {
            if !current.is_empty() {
                lines.push(make_line(
                    std::mem::take(&mut current),
                    glyph_width,
                    line_height,
                    lines.len(),
                ));
            }
            if word_len <= max_chars {
                current.push_str(word);
            } else {
                let mut chunk = String::new();
                for ch in word.chars() {
                    chunk.push(ch);
                    if chunk.chars().count() >= max_chars {
                        lines.push(make_line(
                            std::mem::take(&mut chunk),
                            glyph_width,
                            line_height,
                            lines.len(),
                        ));
                    }
                }
                current = chunk;
            }
        }
    }
    if !current.is_empty() {
        lines.push(make_line(current, glyph_width, line_height, lines.len()));
    }
    lines
}

fn make_line(text: String, glyph_width: f64, line_height: f64, index: usize) -> TextLine {
    let width = text.chars().count() as f64 * glyph_width;
    TextLine {
        text,
        x: 0.0,
        y: index as f64 * line_height,
        width,
        height: line_height,
    }
}

/// Minimal display-list and paint-command generation.
///
/// This is an intermediate vector display list, not a rasterizer or compositor.
/// It intentionally supports a small, explicit subset of CSS paint properties.
pub mod paint {
    use super::{LayoutBox, LayoutNode, LayoutNodeKind, Rect};
    use luo_css::{ComputedStyle, Token, TokenKind};

    const MAX_PAINT_COMMANDS: usize = 200_000;
    const MAX_PAINT_DEPTH: usize = 512;

    #[derive(Debug, Clone, Copy, PartialEq, Eq)]
    pub struct Color {
        pub red: u8,
        pub green: u8,
        pub blue: u8,
        pub alpha: u8,
    }

    impl Color {
        pub const TRANSPARENT: Self = Self {
            red: 0,
            green: 0,
            blue: 0,
            alpha: 0,
        };
        pub const BLACK: Self = Self {
            red: 0,
            green: 0,
            blue: 0,
            alpha: 255,
        };
    }

    #[derive(Debug, Clone, PartialEq)]
    pub enum PaintCommand {
        FillRect {
            rect: Rect,
            color: Color,
        },
        StrokeRect {
            rect: Rect,
            color: Color,
            edges: super::Edges,
        },
        DrawText {
            text: String,
            x: f64,
            y: f64,
            width: f64,
            height: f64,
            color: Color,
        },
    }

    #[derive(Debug, Clone, PartialEq, Eq)]
    pub enum PaintError {
        TreeShapeMismatch,
        TooManyCommands { max: usize },
        DepthExceeded { max: usize },
        InvalidGeometry,
    }

    /// Converts a DOM-derived layout tree and its geometry into ordered paint commands.
    pub fn build_display_list(
        node: &LayoutNode,
        layout: &LayoutBox,
    ) -> Result<Vec<PaintCommand>, PaintError> {
        let mut commands = Vec::new();
        paint_node(node, layout, 0, &mut commands)?;
        Ok(commands)
    }

    fn paint_node(
        node: &LayoutNode,
        layout: &LayoutBox,
        depth: usize,
        commands: &mut Vec<PaintCommand>,
    ) -> Result<(), PaintError> {
        if depth > MAX_PAINT_DEPTH {
            return Err(PaintError::DepthExceeded {
                max: MAX_PAINT_DEPTH,
            });
        }
        if node.kind != layout.kind {
            return Err(PaintError::TreeShapeMismatch);
        }
        // The current block-flow layout flattens inline descendants into the
        // parent's text lines. Only visible block-level DOM children receive
        // corresponding child LayoutBoxes.
        let layout_children: Vec<&LayoutNode> = node
            .children
            .iter()
            .filter(|child| !super::is_display_none(&child.style) && super::is_block_level(child))
            .collect();
        if layout_children.len() != layout.children.len() {
            return Err(PaintError::TreeShapeMismatch);
        }
        validate_rect(layout.rect)?;
        let background = color_property(&node.style, "background-color");
        if background.alpha > 0 && !matches!(node.kind, LayoutNodeKind::Document) {
            push(
                commands,
                PaintCommand::FillRect {
                    rect: layout.rect,
                    color: background,
                },
            )?;
        }

        let border_color = color_property(&node.style, "border-color");
        if border_color.alpha > 0
            && (layout.border.top > 0.0
                || layout.border.right > 0.0
                || layout.border.bottom > 0.0
                || layout.border.left > 0.0)
        {
            push(
                commands,
                PaintCommand::StrokeRect {
                    rect: layout.rect,
                    color: border_color,
                    edges: layout.border,
                },
            )?;
        }

        let text_color = color_property(&node.style, "color");
        for line in &layout.text_lines {
            let x = layout.rect.x + line.x;
            let y = layout.rect.y + line.y;
            if !x.is_finite()
                || !y.is_finite()
                || !line.width.is_finite()
                || !line.height.is_finite()
                || line.width < 0.0
                || line.height < 0.0
            {
                return Err(PaintError::InvalidGeometry);
            }
            push(
                commands,
                PaintCommand::DrawText {
                    text: line.text.clone(),
                    x,
                    y,
                    width: line.width,
                    height: line.height,
                    color: text_color,
                },
            )?;
        }

        for (child, child_layout) in layout_children.into_iter().zip(&layout.children) {
            paint_node(child, child_layout, depth + 1, commands)?;
        }
        Ok(())
    }

    fn push(commands: &mut Vec<PaintCommand>, command: PaintCommand) -> Result<(), PaintError> {
        if commands.len() >= MAX_PAINT_COMMANDS {
            return Err(PaintError::TooManyCommands {
                max: MAX_PAINT_COMMANDS,
            });
        }
        commands.push(command);
        Ok(())
    }

    fn validate_rect(rect: Rect) -> Result<(), PaintError> {
        if !rect.x.is_finite()
            || !rect.y.is_finite()
            || !rect.width.is_finite()
            || !rect.height.is_finite()
            || rect.width < 0.0
            || rect.height < 0.0
        {
            return Err(PaintError::InvalidGeometry);
        }
        Ok(())
    }

    fn color_property(style: &ComputedStyle, property: &str) -> Color {
        let Some(tokens) = style.get(property) else {
            return if property == "color" {
                Color::BLACK
            } else {
                Color::TRANSPARENT
            };
        };
        parse_color(tokens).unwrap_or(if property == "color" {
            Color::BLACK
        } else {
            Color::TRANSPARENT
        })
    }

    fn parse_color(tokens: &[Token]) -> Option<Color> {
        let meaningful: Vec<&TokenKind> = tokens
            .iter()
            .filter(|token| !matches!(token.kind, TokenKind::Whitespace))
            .map(|token| &token.kind)
            .collect();
        match meaningful.as_slice() {
            [TokenKind::Ident(name)] => match name.to_ascii_lowercase().as_str() {
                "transparent" => Some(Color::TRANSPARENT),
                "black" => Some(Color::BLACK),
                "white" => Some(Color {
                    red: 255,
                    green: 255,
                    blue: 255,
                    alpha: 255,
                }),
                "red" => Some(Color {
                    red: 255,
                    green: 0,
                    blue: 0,
                    alpha: 255,
                }),
                "green" => Some(Color {
                    red: 0,
                    green: 128,
                    blue: 0,
                    alpha: 255,
                }),
                "blue" => Some(Color {
                    red: 0,
                    green: 0,
                    blue: 255,
                    alpha: 255,
                }),
                "gray" | "grey" => Some(Color {
                    red: 128,
                    green: 128,
                    blue: 128,
                    alpha: 255,
                }),
                _ => None,
            },
            [TokenKind::Hash(value)] => parse_hex(value),
            _ => None,
        }
    }

    fn parse_hex(value: &str) -> Option<Color> {
        let bytes = value.as_bytes();
        let (red, green, blue, alpha) = match bytes.len() {
            3 => (
                hex_pair(bytes[0], bytes[0])?,
                hex_pair(bytes[1], bytes[1])?,
                hex_pair(bytes[2], bytes[2])?,
                255,
            ),
            4 => (
                hex_pair(bytes[0], bytes[0])?,
                hex_pair(bytes[1], bytes[1])?,
                hex_pair(bytes[2], bytes[2])?,
                hex_pair(bytes[3], bytes[3])?,
            ),
            6 => (
                hex_pair(bytes[0], bytes[1])?,
                hex_pair(bytes[2], bytes[3])?,
                hex_pair(bytes[4], bytes[5])?,
                255,
            ),
            8 => (
                hex_pair(bytes[0], bytes[1])?,
                hex_pair(bytes[2], bytes[3])?,
                hex_pair(bytes[4], bytes[5])?,
                hex_pair(bytes[6], bytes[7])?,
            ),
            _ => return None,
        };
        Some(Color {
            red,
            green,
            blue,
            alpha,
        })
    }

    fn hex_pair(high: u8, low: u8) -> Option<u8> {
        Some(hex_digit(high)? * 16 + hex_digit(low)?)
    }

    fn hex_digit(value: u8) -> Option<u8> {
        match value {
            b'0'..=b'9' => Some(value - b'0'),
            b'a'..=b'f' => Some(value - b'a' + 10),
            b'A'..=b'F' => Some(value - b'A' + 10),
            _ => None,
        }
    }

    /// One already-shaped glyph coverage bitmap supplied by a font backend.
    #[derive(Debug, Clone, Copy)]
    pub struct GlyphBitmap<'a> {
        pub width: u16,
        pub height: u16,
        pub bearing_x: i16,
        pub bearing_y: i16,
        pub advance_x: f32,
        pub alpha: &'a [u8],
    }
    pub trait GlyphProvider {
        fn glyph(&self, character: char) -> Option<GlyphBitmap<'_>>;
    }
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct TextRasterStats {
        pub rendered_glyphs: usize,
        pub missing_glyphs: usize,
    }
    const MAX_GLYPH_DIMENSION: u16 = 256;
    const MAX_TEXT_GLYPHS: usize = 1_000_000;

    /// Bounded CPU raster output for shape commands. Text runs are counted but
    /// deliberately not painted until Luo has a real font shaping/raster backend.
    #[derive(Debug, Clone, PartialEq, Eq)]
    pub struct RasterFrame {
        pub width: u32,
        pub height: u32,
        /// Row-major, non-premultiplied RGBA8 pixels.
        pub rgba: Vec<u8>,
        pub skipped_text_runs: usize,
    }

    #[derive(Debug, Clone, PartialEq, Eq)]
    pub enum RasterError {
        InvalidDimensions,
        SurfaceTooLarge { max_pixels: usize },
        InvalidCommandGeometry,
        InvalidGlyph,
        TooManyGlyphs { max: usize },
    }

    const MAX_RASTER_PIXELS: usize = 16_777_216;

    /// Rasterizes solid fills and rectangular borders with clipping and source-over alpha.
    /// Text commands are reported in skipped_text_runs; they are never silently approximated.
    pub fn rasterize_shapes(
        commands: &[PaintCommand],
        width: u32,
        height: u32,
        clear: Color,
    ) -> Result<RasterFrame, RasterError> {
        rasterize_internal(commands, width, height, clear, None).map(|(frame, _)| frame)
    }

    /// Rasterizes shapes and glyph masks in original display-list order.
    pub fn rasterize_with_glyphs(
        commands: &[PaintCommand],
        width: u32,
        height: u32,
        clear: Color,
        font: &dyn GlyphProvider,
    ) -> Result<(RasterFrame, TextRasterStats), RasterError> {
        rasterize_internal(commands, width, height, clear, Some(font))
    }

    fn rasterize_internal(
        commands: &[PaintCommand],
        width: u32,
        height: u32,
        clear: Color,
        font: Option<&dyn GlyphProvider>,
    ) -> Result<(RasterFrame, TextRasterStats), RasterError> {
        let pixel_count = (width as usize)
            .checked_mul(height as usize)
            .ok_or(RasterError::InvalidDimensions)?;
        if width == 0 || height == 0 {
            return Err(RasterError::InvalidDimensions);
        }
        if pixel_count > MAX_RASTER_PIXELS {
            return Err(RasterError::SurfaceTooLarge {
                max_pixels: MAX_RASTER_PIXELS,
            });
        }
        let byte_count = pixel_count
            .checked_mul(4)
            .ok_or(RasterError::InvalidDimensions)?;
        let mut rgba = vec![0; byte_count];
        for pixel in rgba.as_chunks_mut::<4>().0 {
            pixel.copy_from_slice(&[clear.red, clear.green, clear.blue, clear.alpha]);
        }
        let mut skipped_text_runs = 0usize;
        let mut stats = TextRasterStats {
            rendered_glyphs: 0,
            missing_glyphs: 0,
        };
        let mut glyph_count = 0usize;
        for command in commands {
            match command {
                PaintCommand::FillRect { rect, color } => {
                    validate_raster_rect(*rect)?;
                    fill_rect(&mut rgba, width, height, *rect, *color);
                }
                PaintCommand::StrokeRect { rect, color, edges } => {
                    validate_raster_rect(*rect)?;
                    for edge in [edges.top, edges.right, edges.bottom, edges.left] {
                        if !edge.is_finite() || edge < 0.0 {
                            return Err(RasterError::InvalidCommandGeometry);
                        }
                    }
                    fill_rect(
                        &mut rgba,
                        width,
                        height,
                        Rect {
                            x: rect.x,
                            y: rect.y,
                            width: rect.width,
                            height: edges.top.min(rect.height),
                        },
                        *color,
                    );
                    fill_rect(
                        &mut rgba,
                        width,
                        height,
                        Rect {
                            x: rect.x + (rect.width - edges.right).max(0.0),
                            y: rect.y,
                            width: edges.right.min(rect.width),
                            height: rect.height,
                        },
                        *color,
                    );
                    fill_rect(
                        &mut rgba,
                        width,
                        height,
                        Rect {
                            x: rect.x,
                            y: rect.y + (rect.height - edges.bottom).max(0.0),
                            width: rect.width,
                            height: edges.bottom.min(rect.height),
                        },
                        *color,
                    );
                    fill_rect(
                        &mut rgba,
                        width,
                        height,
                        Rect {
                            x: rect.x,
                            y: rect.y,
                            width: edges.left.min(rect.width),
                            height: rect.height,
                        },
                        *color,
                    );
                }
                PaintCommand::DrawText {
                    text,
                    x,
                    y,
                    width: tw,
                    height: th,
                    color,
                } => {
                    if !x.is_finite()
                        || !y.is_finite()
                        || !tw.is_finite()
                        || !th.is_finite()
                        || *tw < 0.0
                        || *th < 0.0
                    {
                        return Err(RasterError::InvalidCommandGeometry);
                    }
                    let Some(font) = font else {
                        skipped_text_runs += 1;
                        continue;
                    };
                    let mut pen_x = *x as f32;
                    for ch in text.chars() {
                        glyph_count = glyph_count.saturating_add(1);
                        if glyph_count > MAX_TEXT_GLYPHS {
                            return Err(RasterError::TooManyGlyphs {
                                max: MAX_TEXT_GLYPHS,
                            });
                        }
                        let Some(glyph) = font.glyph(ch) else {
                            stats.missing_glyphs += 1;
                            continue;
                        };
                        let expected = (glyph.width as usize)
                            .checked_mul(glyph.height as usize)
                            .ok_or(RasterError::InvalidGlyph)?;
                        if glyph.width > MAX_GLYPH_DIMENSION
                            || glyph.height > MAX_GLYPH_DIMENSION
                            || expected != glyph.alpha.len()
                            || !glyph.advance_x.is_finite()
                            || glyph.advance_x < 0.0
                        {
                            return Err(RasterError::InvalidGlyph);
                        }
                        draw_glyph(
                            &mut rgba,
                            width,
                            height,
                            pen_x + glyph.bearing_x as f32,
                            *y as f32 + glyph.bearing_y as f32,
                            glyph,
                            *color,
                        );
                        pen_x += glyph.advance_x;
                        stats.rendered_glyphs += 1;
                    }
                }
            }
        }
        Ok((
            RasterFrame {
                width,
                height,
                rgba,
                skipped_text_runs,
            },
            stats,
        ))
    }

    fn draw_glyph(
        buffer: &mut [u8],
        sw: u32,
        sh: u32,
        ox: f32,
        oy: f32,
        glyph: GlyphBitmap<'_>,
        color: Color,
    ) {
        if color.alpha == 0 {
            return;
        }
        for gy in 0..glyph.height as usize {
            for gx in 0..glyph.width as usize {
                let coverage = glyph.alpha[gy * glyph.width as usize + gx] as u32;
                let px = ox + gx as f32;
                let py = oy + gy as f32;
                if coverage == 0
                    || !px.is_finite()
                    || !py.is_finite()
                    || px < 0.0
                    || py < 0.0
                    || px >= sw as f32
                    || py >= sh as f32
                {
                    continue;
                }
                let offset = ((py as usize * sw as usize) + px as usize) * 4;
                let alpha = (color.alpha as u32 * coverage + 127) / 255;
                blend_pixel(
                    &mut buffer[offset..offset + 4],
                    Color {
                        red: color.red,
                        green: color.green,
                        blue: color.blue,
                        alpha: alpha as u8,
                    },
                );
            }
        }
    }

    fn validate_raster_rect(rect: Rect) -> Result<(), RasterError> {
        if !rect.x.is_finite()
            || !rect.y.is_finite()
            || !rect.width.is_finite()
            || !rect.height.is_finite()
            || rect.width < 0.0
            || rect.height < 0.0
        {
            return Err(RasterError::InvalidCommandGeometry);
        }
        Ok(())
    }

    fn fill_rect(
        buffer: &mut [u8],
        surface_width: u32,
        surface_height: u32,
        rect: Rect,
        color: Color,
    ) {
        if color.alpha == 0 || rect.width == 0.0 || rect.height == 0.0 {
            return;
        }
        let left = rect.x.floor().max(0.0).min(surface_width as f64) as u32;
        let top = rect.y.floor().max(0.0).min(surface_height as f64) as u32;
        let right = (rect.x + rect.width)
            .ceil()
            .max(0.0)
            .min(surface_width as f64) as u32;
        let bottom = (rect.y + rect.height)
            .ceil()
            .max(0.0)
            .min(surface_height as f64) as u32;
        if right <= left || bottom <= top {
            return;
        }
        for y in top..bottom {
            for x in left..right {
                let offset = ((y as usize * surface_width as usize) + x as usize) * 4;
                blend_pixel(&mut buffer[offset..offset + 4], color);
            }
        }
    }

    fn blend_pixel(destination: &mut [u8], source: Color) {
        let source_alpha = source.alpha as u32;
        if source_alpha == 255 {
            destination.copy_from_slice(&[source.red, source.green, source.blue, 255]);
            return;
        }
        if source_alpha == 0 {
            return;
        }
        let destination_alpha = destination[3] as u32;
        let inverse = 255 - source_alpha;
        let out_alpha = source_alpha + (destination_alpha * inverse + 127) / 255;
        if out_alpha == 0 {
            destination.copy_from_slice(&[0, 0, 0, 0]);
            return;
        }
        for (index, channel) in [source.red, source.green, source.blue]
            .into_iter()
            .enumerate()
        {
            let premultiplied = channel as u32 * source_alpha
                + (destination[index] as u32 * destination_alpha * inverse + 127) / 255;
            destination[index] = ((premultiplied + out_alpha / 2) / out_alpha).min(255) as u8;
        }
        destination[3] = out_alpha.min(255) as u8;
    }

    #[cfg(test)]
    mod tests {
        use super::*;
        use crate::{layout, LayoutViewport};

        #[test]
        fn emits_background_border_and_text_commands_from_html_and_css() {
            let document =
                luo_dom::parse_fragment("<div class=card>Hello <span>world</span></div>").unwrap();
            let rules = luo_css::parse_stylesheet(
                ".card { background-color: #123456; color: white; border-width: 2px; border-color: red }"
            ).unwrap();
            let styled = luo_css::compute_document_styles(&document, &rules);
            let tree = crate::build_styled_layout_tree(&styled).unwrap();
            let geometry = layout(
                &tree,
                LayoutViewport {
                    width: 320.0,
                    height: 200.0,
                    root_font_size: 16.0,
                },
            )
            .unwrap();
            let commands = build_display_list(&tree, &geometry).unwrap();

            assert!(commands.iter().any(|command| matches!(
                command,
                PaintCommand::FillRect {
                    color: Color {
                        red: 0x12,
                        green: 0x34,
                        blue: 0x56,
                        alpha: 255
                    },
                    ..
                }
            )));
            assert!(commands.iter().any(|command| matches!(
                command,
                PaintCommand::StrokeRect {
                    color: Color {
                        red: 255,
                        green: 0,
                        blue: 0,
                        alpha: 255
                    },
                    ..
                }
            )));
            assert!(commands.iter().any(|command| matches!(
                command,
                PaintCommand::DrawText { text, color: Color { red: 255, green: 255, blue: 255, alpha: 255 }, .. }
                    if text == "Hello world"
            )));
        }

        #[test]
        fn rasterizes_clipped_rectangles_and_alpha_blends() {
            let commands = vec![
                PaintCommand::FillRect {
                    rect: Rect {
                        x: -1.0,
                        y: 0.0,
                        width: 3.0,
                        height: 1.0,
                    },
                    color: Color {
                        red: 255,
                        green: 0,
                        blue: 0,
                        alpha: 255,
                    },
                },
                PaintCommand::FillRect {
                    rect: Rect {
                        x: 0.0,
                        y: 0.0,
                        width: 1.0,
                        height: 1.0,
                    },
                    color: Color {
                        red: 0,
                        green: 0,
                        blue: 255,
                        alpha: 128,
                    },
                },
                PaintCommand::DrawText {
                    text: "pending font backend".into(),
                    x: 0.0,
                    y: 0.0,
                    width: 10.0,
                    height: 10.0,
                    color: Color::BLACK,
                },
            ];
            let frame = rasterize_shapes(&commands, 2, 2, Color::TRANSPARENT).unwrap();
            assert_eq!(frame.skipped_text_runs, 1);
            assert_eq!(&frame.rgba[0..4], &[127, 0, 128, 255]);
            assert_eq!(&frame.rgba[4..8], &[255, 0, 0, 255]);
            assert_eq!(&frame.rgba[8..12], &[0, 0, 0, 0]);
            assert_eq!(&frame.rgba[12..16], &[0, 0, 0, 0]);
        }

        struct TestFont;
        impl GlyphProvider for TestFont {
            fn glyph(&self, ch: char) -> Option<GlyphBitmap<'_>> {
                static A: [u8; 4] = [255, 0, 0, 255];
                if ch != 'A' {
                    return None;
                }
                Some(GlyphBitmap {
                    width: 2,
                    height: 2,
                    bearing_x: 0,
                    bearing_y: 0,
                    advance_x: 3.0,
                    alpha: &A,
                })
            }
        }

        #[test]
        fn rasterizes_glyph_masks_in_display_list_order() {
            let commands = vec![
                PaintCommand::FillRect {
                    rect: Rect {
                        x: 0.0,
                        y: 0.0,
                        width: 2.0,
                        height: 2.0,
                    },
                    color: Color {
                        red: 0,
                        green: 0,
                        blue: 255,
                        alpha: 255,
                    },
                },
                PaintCommand::DrawText {
                    text: "A?".into(),
                    x: 0.0,
                    y: 0.0,
                    width: 6.0,
                    height: 3.0,
                    color: Color {
                        red: 255,
                        green: 0,
                        blue: 0,
                        alpha: 255,
                    },
                },
            ];
            let (frame, stats) =
                rasterize_with_glyphs(&commands, 4, 2, Color::TRANSPARENT, &TestFont).unwrap();
            assert_eq!(
                stats,
                TextRasterStats {
                    rendered_glyphs: 1,
                    missing_glyphs: 1
                }
            );
            assert_eq!(&frame.rgba[0..4], &[255, 0, 0, 255]);
            assert_eq!(&frame.rgba[4..8], &[0, 0, 255, 255]);
        }

        #[test]
        fn rejects_malformed_glyph_masks() {
            struct BrokenFont;
            impl GlyphProvider for BrokenFont {
                fn glyph(&self, _: char) -> Option<GlyphBitmap<'_>> {
                    Some(GlyphBitmap {
                        width: 2,
                        height: 2,
                        bearing_x: 0,
                        bearing_y: 0,
                        advance_x: f32::NAN,
                        alpha: &[255],
                    })
                }
            }
            let commands = vec![PaintCommand::DrawText {
                text: "x".into(),
                x: 0.0,
                y: 0.0,
                width: 2.0,
                height: 2.0,
                color: Color::BLACK,
            }];
            assert_eq!(
                rasterize_with_glyphs(&commands, 2, 2, Color::TRANSPARENT, &BrokenFont),
                Err(RasterError::InvalidGlyph)
            );
        }

        #[test]
        fn rejects_zero_and_oversized_raster_surfaces() {
            assert_eq!(
                rasterize_shapes(&[], 0, 10, Color::BLACK),
                Err(RasterError::InvalidDimensions)
            );
            assert_eq!(
                rasterize_shapes(&[], 5000, 5000, Color::BLACK),
                Err(RasterError::SurfaceTooLarge {
                    max_pixels: MAX_RASTER_PIXELS
                })
            );
        }

        #[test]
        fn rejects_non_finite_paint_geometry() {
            let commands = vec![PaintCommand::FillRect {
                rect: Rect {
                    x: f64::NAN,
                    y: 0.0,
                    width: 1.0,
                    height: 1.0,
                },
                color: Color::BLACK,
            }];
            assert_eq!(
                rasterize_shapes(&commands, 2, 2, Color::TRANSPARENT),
                Err(RasterError::InvalidCommandGeometry)
            );
        }

        #[test]
        fn rejects_mismatched_layout_and_dom_trees() {
            let document = luo_dom::parse_fragment("<div>text</div>").unwrap();
            let rules = Vec::new();
            let styled = luo_css::compute_document_styles(&document, &rules);
            let tree = crate::build_styled_layout_tree(&styled).unwrap();
            let geometry = layout(
                &tree,
                LayoutViewport {
                    width: 100.0,
                    height: 100.0,
                    root_font_size: 16.0,
                },
            )
            .unwrap();
            let wrong = LayoutBox {
                kind: LayoutNodeKind::Element("wrong".into()),
                ..geometry.clone()
            };
            assert_eq!(
                build_display_list(&tree, &wrong),
                Err(PaintError::TreeShapeMismatch)
            );
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use luo_css::{compute_style, parse_declarations, CascadedStyle};

    fn empty_style() -> ComputedStyle {
        compute_style(&CascadedStyle::default(), None)
    }

    fn style_with(declarations: &str) -> ComputedStyle {
        let parsed = parse_declarations(declarations).unwrap();
        let properties = parsed
            .into_iter()
            .map(|declaration| {
                (
                    declaration.property,
                    luo_css::CascadedValue {
                        value: declaration.value,
                        important: declaration.important,
                        specificity: Default::default(),
                        source_order: 0,
                        declaration_order: 0,
                    },
                )
            })
            .collect();
        compute_style(&CascadedStyle { properties }, None)
    }

    fn element(tag: &str, style: ComputedStyle, children: Vec<LayoutNode>) -> LayoutNode {
        LayoutNode {
            kind: LayoutNodeKind::Element(tag.into()),
            style,
            text: None,
            children,
        }
    }

    fn text(value: &str) -> LayoutNode {
        LayoutNode {
            kind: LayoutNodeKind::Element("#text".into()),
            style: empty_style(),
            text: Some(value.into()),
            children: Vec::new(),
        }
    }

    #[test]
    fn block_children_stack_vertically_and_fill_available_width() {
        let root = element(
            "body",
            empty_style(),
            vec![
                element("div", style_with("height: 20px"), vec![]),
                element("div", style_with("height: 30px"), vec![]),
            ],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 320.0,
                height: 600.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.children.len(), 2);
        assert_eq!(result.children[0].rect.width, 320.0);
        assert_eq!(result.children[0].rect.height, 20.0);
        assert_eq!(result.children[1].rect.y, 20.0);
        assert_eq!(result.children[1].rect.height, 30.0);
        assert_eq!(result.content_size.height, 50.0);
    }

    #[test]
    fn box_model_applies_padding_border_and_margin() {
        let root = element(
            "div",
            style_with(
                "width: 100px; height: 40px; margin: 5px 7px; padding: 2px 3px; border-width: 1px",
            ),
            vec![],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 300.0,
                height: 200.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.rect.x, 7.0);
        assert_eq!(result.rect.y, 5.0);
        assert_eq!(result.rect.width, 108.0);
        assert_eq!(result.rect.height, 46.0);
        assert_eq!(result.margin.left, 7.0);
        assert_eq!(result.padding.top, 2.0);
    }

    #[test]
    fn text_wraps_to_available_width_with_bounded_approximate_metrics() {
        let root = element(
            "p",
            empty_style(),
            vec![text("one two three four five six")],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 64.0,
                height: 200.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert!(result.text_lines.len() > 1);
        assert!(result.text_lines.iter().all(|line| line.width <= 64.0));
    }

    #[test]
    fn display_none_removes_a_subtree_from_layout() {
        let root = element(
            "body",
            empty_style(),
            vec![
                element("div", style_with("display: none; height: 100px"), vec![]),
                element("div", style_with("height: 10px"), vec![]),
            ],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 200.0,
                height: 100.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.children.len(), 1);
        assert_eq!(result.children[0].rect.height, 10.0);
    }

    #[test]
    fn resolves_percentage_width_against_containing_block() {
        let root = element(
            "body",
            empty_style(),
            vec![element(
                "div",
                style_with("width: 50%; height: 10px"),
                vec![],
            )],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 320.0,
                height: 200.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.children[0].content_size.width, 160.0);
    }

    #[test]
    fn border_box_sizing_includes_padding_and_border_inside_declared_size() {
        let root = element(
            "div",
            style_with("box-sizing: border-box; width: 100px; height: 50px; padding: 10px; border-width: 1px"),
            vec![],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 300.0,
                height: 200.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.rect.width, 100.0);
        assert_eq!(result.rect.height, 50.0);
        assert_eq!(result.content_size.width, 78.0);
        assert_eq!(result.content_size.height, 28.0);
    }

    #[test]
    fn percentage_height_stays_auto_without_a_definite_containing_height() {
        let root = element(
            "body",
            empty_style(),
            vec![element(
                "div",
                style_with("height: 50%"),
                vec![text("hello")],
            )],
        );
        let result = layout(
            &root,
            LayoutViewport {
                width: 300.0,
                height: 200.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();
        assert_eq!(result.children[0].content_size.height, 19.2);
    }

    #[test]
    fn rejects_invalid_viewport_dimensions() {
        let root = element("body", empty_style(), vec![]);
        assert_eq!(
            layout(
                &root,
                LayoutViewport {
                    width: f64::NAN,
                    height: 100.0,
                    root_font_size: 16.0
                }
            ),
            Err(LayoutError::InvalidViewport)
        );
    }

    #[test]
    fn builds_and_lays_out_html_dom_with_computed_css_styles() {
        let document =
            luo_dom::parse_fragment("<main><p class=lead>Hello <strong>world</strong></p></main>")
                .unwrap();
        let rules =
            luo_css::parse_stylesheet("main { display: block } .lead { width: 50%; color: red }")
                .unwrap();
        let styled = luo_css::compute_document_styles(&document, &rules);
        let tree = build_styled_layout_tree(&styled).unwrap();
        let result = layout(
            &tree,
            LayoutViewport {
                width: 400.0,
                height: 600.0,
                root_font_size: 16.0,
            },
        )
        .unwrap();

        assert_eq!(result.children.len(), 1);
        assert_eq!(result.children[0].children.len(), 1);
        let paragraph = &result.children[0].children[0];
        assert!((paragraph.rect.width - 200.0).abs() < 0.001);
        assert_eq!(
            paragraph
                .text_lines
                .iter()
                .map(|line| line.text.as_str())
                .collect::<Vec<_>>(),
            vec!["Hello world"]
        );
    }

    #[test]
    fn style_builder_receives_parent_computed_style() {
        let dom = Node::Element {
            tag: "div".into(),
            attributes: vec![],
            children: vec![Node::Element {
                tag: "p".into(),
                attributes: vec![],
                children: vec![Node::Text("hello".into())],
            }],
        };
        let tree = build_layout_tree(&dom, |node, parent| {
            let mut style = empty_style();
            if matches!(node, Node::Element { tag, .. } if tag == "div") {
                style
                    .properties
                    .insert("--parent".into(), luo_css::tokenize("yes").unwrap());
            }
            if matches!(node, Node::Element { tag, .. } if tag == "p") {
                assert!(parent.and_then(|value| value.get("--parent")).is_some());
            }
            style
        })
        .unwrap();
        assert_eq!(tree.children.len(), 1);
    }
}
