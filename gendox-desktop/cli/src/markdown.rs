//! Markdown for a terminal, as the answer streams: headings, bold, inline code, code blocks, lists,
//! quotes and links. Only crossterm's styles; text the server sends is cleaned of control characters
//! before any style is added.

use crate::ui::terminal_text;
use crossterm::style::Stylize;

/// Renders streamed text line by line. Part of a line is written as soon as it can no longer change
/// how it looks (no open `**`, backtick or link), so a long paragraph still appears as it is written.
#[derive(Default)]
pub struct Markdown {
    pending: String,
    /// part of the current line is already written, in this style
    open: Option<Line>,
    code: bool,
}

#[derive(Clone, Copy, PartialEq)]
enum Line {
    Text,
    Heading,
    Quote,
    Code,
}

impl Markdown {
    /// The styled text to write for this piece of the answer; it may hold back the end of a line.
    pub fn push(&mut self, text: &str) -> String {
        self.pending.push_str(&terminal_text(text));
        let mut out = String::new();
        while let Some(end) = self.pending.find('\n') {
            let line: String = self.pending.drain(..=end).collect();
            out.push_str(&self.part(line.trim_end_matches('\n'), true));
        }
        if let Some(cut) = self.safe_cut() {
            let part: String = self.pending.drain(..cut).collect();
            out.push_str(&self.part(&part, false));
        }
        out
    }

    /// Writes what is held back, ending the line: the answer is over, or something else is shown.
    pub fn finish(&mut self) -> String {
        let rest = std::mem::take(&mut self.pending);
        let out = if rest.is_empty() && self.open.is_none() {
            String::new()
        } else {
            self.part(&rest, true)
        };
        self.code = false;
        out
    }

    pub fn line_open(&self) -> bool {
        self.open.is_some() || !self.pending.is_empty()
    }

    // Where the held-back text can be cut: after a space, with no open marker before it.
    fn safe_cut(&self) -> Option<usize> {
        let text = &self.pending;
        if self.open.is_none() {
            let start = text.trim_start();
            // a line that may still become a fence, a heading, a list item or a quote waits for its marker
            if start.starts_with('`') || start.len() < 4 && !text.contains(' ') {
                return None;
            }
        }
        if self.code || self.open == Some(Line::Code) {
            return (!text.is_empty()).then_some(text.len());
        }
        let mut cut = None;
        for (index, _) in text.match_indices(' ') {
            let prefix = &text[..=index];
            let links_closed = prefix
                .rfind('[')
                .is_none_or(|open| prefix[open..].contains(')'));
            if prefix.matches('`').count() % 2 == 0
                && prefix.matches("**").count() % 2 == 0
                && links_closed
            {
                cut = Some(index + 1);
            }
        }
        cut
    }

    fn part(&mut self, text: &str, end: bool) -> String {
        let mut out = String::new();
        let kind = match self.open {
            Some(kind) => {
                out.push_str(&self.style(kind, text));
                kind
            }
            None => {
                let (kind, line) = self.start(text, end);
                out.push_str(&line);
                kind
            }
        };
        if end {
            if kind != Line::Code || !out.is_empty() || self.open.is_some() {
                out.push('\n');
            }
            self.open = None;
        } else {
            self.open = Some(kind);
        }
        out
    }

    // The start of a line: its block marker decides how the whole line looks.
    fn start(&mut self, text: &str, end: bool) -> (Line, String) {
        let trimmed = text.trim_start();
        if end && trimmed.starts_with("```") {
            self.code = !self.code;
            let language = trimmed.trim_start_matches('`').trim();
            return if self.code && !language.is_empty() {
                (
                    Line::Code,
                    format!("{}", format!("  {language}").dark_grey()),
                )
            } else {
                (Line::Code, String::new())
            };
        }
        if self.code {
            return (Line::Code, format!("{}{}", "  │ ".dark_grey(), text.cyan()));
        }
        let indent = &text[..text.len() - trimmed.len()];
        if let Some(rest) = heading(trimmed) {
            return (Line::Heading, self.style(Line::Heading, rest));
        }
        if end && is_rule(trimmed) {
            return (
                Line::Text,
                format!("{}", "────────────────────────".dark_grey()),
            );
        }
        if let Some(rest) = trimmed.strip_prefix("> ") {
            return (
                Line::Quote,
                format!("{}{}", "│ ".dark_grey(), self.style(Line::Quote, rest)),
            );
        }
        for bullet in ["- ", "* ", "+ "] {
            if let Some(rest) = trimmed.strip_prefix(bullet) {
                return (
                    Line::Text,
                    format!("{indent}{}{}", "• ".dark_grey(), inline(rest)),
                );
            }
        }
        if let Some((number, rest)) = ordered(trimmed) {
            return (
                Line::Text,
                format!("{indent}{} {}", number.dark_grey(), inline(rest)),
            );
        }
        (Line::Text, inline(text))
    }

    fn style(&self, kind: Line, text: &str) -> String {
        match kind {
            Line::Heading => format!("{}", plain(text).bold()),
            Line::Quote => format!("{}", plain(text).italic()),
            Line::Code => format!("{}", text.cyan()),
            Line::Text => inline(text),
        }
    }
}

fn heading(line: &str) -> Option<&str> {
    let hashes = line.chars().take_while(|c| *c == '#').count();
    (1..=6)
        .contains(&hashes)
        .then(|| line[hashes..].strip_prefix(' '))
        .flatten()
}

fn is_rule(line: &str) -> bool {
    let line = line.trim();
    line.len() >= 3
        && ["-", "*", "_"]
            .iter()
            .any(|c| line.chars().all(|x| x.to_string() == *c))
}

fn ordered(line: &str) -> Option<(&str, &str)> {
    let digits = line.chars().take_while(char::is_ascii_digit).count();
    if digits == 0 || digits > 3 {
        return None;
    }
    let rest = line[digits..].strip_prefix(". ")?;
    Some((&line[..digits + 1], rest))
}

/// The text without inline markers, for lines that carry one style of their own.
fn plain(text: &str) -> String {
    text.replace("**", "").replace('`', "")
}

/// `code`, **bold** and [links](https://…) inside a line.
pub fn inline(text: &str) -> String {
    let mut out = String::new();
    let mut rest = text;
    while !rest.is_empty() {
        let next = ["`", "**", "["]
            .iter()
            .filter_map(|marker| rest.find(marker).map(|at| (at, *marker)))
            .min_by_key(|(at, _)| *at);
        let Some((at, marker)) = next else {
            out.push_str(rest);
            break;
        };
        out.push_str(&rest[..at]);
        let after = &rest[at + marker.len()..];
        let styled = match marker {
            "`" => after
                .find('`')
                .map(|end| (format!("{}", after[..end].cyan()), end + 1)),
            "**" => after
                .find("**")
                .map(|end| (format!("{}", after[..end].bold()), end + 2)),
            _ => link(after),
        };
        match styled {
            Some((styled, used)) => {
                out.push_str(&styled);
                rest = &after[used..];
            }
            None => {
                out.push_str(marker);
                rest = after;
            }
        }
    }
    out
}

fn link(after: &str) -> Option<(String, usize)> {
    let close = after.find("](")?;
    let end = after[close + 2..].find(')')? + close + 2;
    let (label, url) = (&after[..close], &after[close + 2..end]);
    if label.contains('[') {
        return None;
    }
    let shown = if label == url || label.is_empty() {
        format!("{}", url.underlined())
    } else {
        format!("{} {}", label.underlined(), format!("({url})").dark_grey())
    };
    Some((shown, end + 1))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn strip(text: &str) -> String {
        let mut out = String::new();
        let mut chars = text.chars().peekable();
        while let Some(c) = chars.next() {
            if c == '\x1b' {
                for c in chars.by_ref() {
                    if c.is_ascii_alphabetic() {
                        break;
                    }
                }
            } else {
                out.push(c);
            }
        }
        out
    }

    fn render(chunks: &[&str]) -> String {
        let mut markdown = Markdown::default();
        let mut out: String = chunks.iter().map(|chunk| markdown.push(chunk)).collect();
        out.push_str(&markdown.finish());
        strip(&out)
    }

    #[test]
    fn blocks_and_inline_markers() {
        let text = "# Title\nSome **bold** and `code` with [docs](https://x.dev).\n- one\n2. two\n> quoted\n```rust\nlet x = 1;\n```\nend";
        assert_eq!(
            render(&[text]),
            "Title\nSome bold and code with docs (https://x.dev).\n• one\n2. two\n│ quoted\n  rust\n  │ let x = 1;\nend\n"
        );
    }

    #[test]
    fn streamed_pieces_render_like_the_whole() {
        let text = "Hello **wor ld** and `a b` then [x y](https://e.com) done.\n# Head\n- item";
        let pieces: Vec<String> = text.chars().map(String::from).collect();
        let pieces: Vec<&str> = pieces.iter().map(String::as_str).collect();
        assert_eq!(render(&pieces), render(&[text]));
    }

    #[test]
    fn a_paragraph_appears_before_its_line_ends() {
        let mut markdown = Markdown::default();
        let shown = strip(&markdown.push("A long paragraph that keeps going"));
        assert_eq!(shown, "A long paragraph that keeps ");
        assert!(markdown.line_open());
        let shown = strip(&markdown.push(" with **bold te"));
        assert_eq!(shown, "going with ");
        // an unclosed marker is shown as it is
        assert_eq!(strip(&markdown.finish()), "**bold te\n");
    }

    #[test]
    fn control_characters_are_removed() {
        assert_eq!(render(&["safe\x1b[31m text\x07"]), "safe[31m text\n");
    }
}
