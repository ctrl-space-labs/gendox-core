//! A line editor for the prompt, on crossterm alone: the terminal's own line mode has no cursor keys.
//! Left/Right, Home/End (Ctrl+A/E), word moves (Alt or Ctrl with Left/Right), Backspace/Delete,
//! Ctrl+U/K/W, history with Up/Down, Enter. A message may have several lines: Shift+Enter where the
//! terminal reports it, Alt+Enter, Ctrl+J, or `\` before Enter start a new line, and a pasted text
//! keeps its lines. Ctrl+C, or Ctrl+D on an empty message, ends the input. Raw mode is on only while
//! a message is edited, so output between prompts prints as usual.

use crossterm::{
    cursor,
    event::{
        self, DisableBracketedPaste, EnableBracketedPaste, Event, KeyCode, KeyEvent, KeyEventKind,
        KeyModifiers, KeyboardEnhancementFlags, PopKeyboardEnhancementFlags,
        PushKeyboardEnhancementFlags,
    },
    execute, queue, terminal,
};
use std::{
    io::{self, Write},
    sync::OnceLock,
    time::Duration,
};

/// Continuation lines start under the text of the first one, after the prompt.
const INDENT: &str = "  ";

/// What a key did to the message.
#[derive(Debug, PartialEq)]
pub enum Action {
    Edited,
    Submit(String),
    Cancel,
    Nothing,
}

/// The message being edited and the cursor in it, in characters.
#[derive(Default)]
pub struct Line {
    chars: Vec<char>,
    cursor: usize,
    /// a recalled history entry: its index, and the message typed before recalling
    recalled: Option<(usize, Vec<char>)>,
}

impl Line {
    pub fn text(&self) -> String {
        self.chars.iter().collect()
    }

    pub fn key(&mut self, key: KeyEvent, history: &[String]) -> Action {
        let control = key.modifiers.contains(KeyModifiers::CONTROL);
        let alt = key.modifiers.contains(KeyModifiers::ALT);
        let shift = key.modifiers.contains(KeyModifiers::SHIFT);
        match key.code {
            KeyCode::Enter if shift || alt => self.insert('\n'),
            // `\` then Enter: a new line in any terminal
            KeyCode::Enter if self.cursor > 0 && self.chars[self.cursor - 1] == '\\' => {
                self.chars[self.cursor - 1] = '\n';
            }
            KeyCode::Enter => return Action::Submit(self.text()),
            KeyCode::Char('j') if control => self.insert('\n'),
            KeyCode::Char('c') if control => return Action::Cancel,
            KeyCode::Char('d') if control && self.chars.is_empty() => return Action::Cancel,
            KeyCode::Char('d') if control => self.delete(),
            KeyCode::Char('a') if control => self.cursor = self.line_start(),
            KeyCode::Char('e') if control => self.cursor = self.line_end(),
            KeyCode::Char('b') if control => self.cursor = self.cursor.saturating_sub(1),
            KeyCode::Char('f') if control => self.cursor = (self.cursor + 1).min(self.chars.len()),
            KeyCode::Char('u') if control => {
                let start = self.line_start();
                self.chars.drain(start..self.cursor);
                self.cursor = start;
            }
            KeyCode::Char('k') if control => {
                let end = self.line_end();
                self.chars.drain(self.cursor..end);
            }
            KeyCode::Char('w') if control => {
                let start = self.word_left();
                self.chars.drain(start..self.cursor);
                self.cursor = start;
            }
            KeyCode::Char('b') if alt => self.cursor = self.word_left(),
            KeyCode::Char('f') if alt => self.cursor = self.word_right(),
            KeyCode::Char(_) if control => return Action::Nothing,
            KeyCode::Char(c) => self.insert(c),
            KeyCode::Left if control || alt => self.cursor = self.word_left(),
            KeyCode::Right if control || alt => self.cursor = self.word_right(),
            KeyCode::Left => self.cursor = self.cursor.saturating_sub(1),
            KeyCode::Right => self.cursor = (self.cursor + 1).min(self.chars.len()),
            KeyCode::Home => self.cursor = self.line_start(),
            KeyCode::End => self.cursor = self.line_end(),
            KeyCode::Backspace if self.cursor > 0 => {
                self.cursor -= 1;
                self.chars.remove(self.cursor);
            }
            KeyCode::Delete => self.delete(),
            // within a message of several lines, Up and Down move between its lines first
            KeyCode::Up if self.line_start() > 0 => self.vertical(false),
            KeyCode::Down if self.line_end() < self.chars.len() => self.vertical(true),
            KeyCode::Up => self.recall(history, true),
            KeyCode::Down => self.recall(history, false),
            _ => return Action::Nothing,
        }
        Action::Edited
    }

    /// Text pasted as one piece: its lines stay lines of the message.
    pub fn paste(&mut self, text: &str) {
        for c in text.replace("\r\n", "\n").replace('\r', "\n").chars() {
            if c == '\n' || !c.is_control() {
                self.insert(c);
            } else if c == '\t' {
                self.insert(' ');
            }
        }
    }

    fn insert(&mut self, c: char) {
        self.chars.insert(self.cursor, c);
        self.cursor += 1;
    }

    fn delete(&mut self) {
        if self.cursor < self.chars.len() {
            self.chars.remove(self.cursor);
        }
    }

    fn line_start(&self) -> usize {
        self.chars[..self.cursor]
            .iter()
            .rposition(|c| *c == '\n')
            .map_or(0, |at| at + 1)
    }

    fn line_end(&self) -> usize {
        self.chars[self.cursor..]
            .iter()
            .position(|c| *c == '\n')
            .map_or(self.chars.len(), |at| self.cursor + at)
    }

    // to the same column of the line above or below, or its end when it is shorter
    fn vertical(&mut self, down: bool) {
        let column = self.cursor - self.line_start();
        let start = if down {
            self.line_end() + 1
        } else {
            self.chars[..self.line_start() - 1]
                .iter()
                .rposition(|c| *c == '\n')
                .map_or(0, |at| at + 1)
        };
        let end = self.chars[start..]
            .iter()
            .position(|c| *c == '\n')
            .map_or(self.chars.len(), |at| start + at);
        self.cursor = (start + column).min(end);
    }

    fn word_left(&self) -> usize {
        let mut at = self.cursor;
        while at > 0 && self.chars[at - 1].is_whitespace() {
            at -= 1;
        }
        while at > 0 && !self.chars[at - 1].is_whitespace() {
            at -= 1;
        }
        at
    }

    fn word_right(&self) -> usize {
        let mut at = self.cursor;
        while at < self.chars.len() && self.chars[at].is_whitespace() {
            at += 1;
        }
        while at < self.chars.len() && !self.chars[at].is_whitespace() {
            at += 1;
        }
        at
    }

    // Up goes to older entries; Down back to newer ones, and past the newest to the message being typed.
    fn recall(&mut self, history: &[String], older: bool) {
        if history.is_empty() {
            return;
        }
        let next = match (&self.recalled, older) {
            (None, true) => Some(history.len() - 1),
            (None, false) => return,
            (Some((index, _)), true) => Some(index.saturating_sub(1)),
            (Some((index, _)), false) => (index + 1 < history.len()).then_some(index + 1),
        };
        match next {
            Some(index) => {
                if self.recalled.is_none() {
                    self.recalled = Some((index, self.chars.clone()));
                } else if let Some((at, _)) = &mut self.recalled {
                    *at = index;
                }
                self.chars = history[index].chars().collect();
            }
            None => {
                if let Some((_, typed)) = self.recalled.take() {
                    self.chars = typed;
                }
            }
        }
        self.cursor = self.chars.len();
    }
}

/// Where each position of the message is on screen, (row, column) from the prompt's row, for a
/// terminal `width` columns wide: `positions[i]` is the cursor before character i, and the last one
/// the end. A column equal to `width` is a full row, which wraps when the next character is written.
fn layout(chars: &[char], prompt_width: usize, width: usize) -> Vec<(usize, usize)> {
    let (mut row, mut column) = (0, prompt_width);
    let mut positions = vec![(row, column)];
    for c in chars {
        if *c == '\n' {
            row += 1;
            column = INDENT.len();
        } else {
            if column >= width {
                row += 1;
                column = 0;
            }
            column += 1;
        }
        positions.push((row, column));
    }
    positions
}

/// Where the cursor shows for a position: at a full row's end it is at the next row's start.
fn shown(position: (usize, usize), width: usize) -> (usize, usize) {
    if position.1 >= width {
        (position.0 + 1, 0)
    } else {
        position
    }
}

/// Raw mode, bracketed paste and, where the terminal has it, reports that tell Shift+Enter from
/// Enter, for as long as it lives; also when the edit is cancelled or panics.
struct Raw {
    enhanced: bool,
}

impl Raw {
    fn on() -> io::Result<Self> {
        terminal::enable_raw_mode()?;
        let mut out = io::stdout();
        let _ = execute!(out, EnableBracketedPaste);
        let enhanced = enhanced_keys()
            && execute!(
                out,
                PushKeyboardEnhancementFlags(KeyboardEnhancementFlags::DISAMBIGUATE_ESCAPE_CODES)
            )
            .is_ok();
        Ok(Self { enhanced })
    }
}

impl Drop for Raw {
    fn drop(&mut self) {
        let mut out = io::stdout();
        if self.enhanced {
            let _ = execute!(out, PopKeyboardEnhancementFlags);
        }
        let _ = execute!(out, DisableBracketedPaste);
        let _ = terminal::disable_raw_mode();
    }
}

/// Whether the terminal reports keys with their modifiers (the kitty keyboard protocol): asked once.
fn enhanced_keys() -> bool {
    static SUPPORTED: OnceLock<bool> = OnceLock::new();
    *SUPPORTED.get_or_init(|| terminal::supports_keyboard_enhancement().unwrap_or(false))
}

/// Edits one message after a prompt `prompt_width` columns wide, already written. None when the user
/// ends the input (Ctrl+C, or Ctrl+D on an empty message).
pub async fn read_line(prompt_width: usize, history: &[String]) -> io::Result<Option<String>> {
    let _raw = Raw::on()?;
    let mut line = Line::default();
    // the row of the cursor, counted from the prompt's row
    let mut row = 0;
    loop {
        let event = tokio::task::spawn_blocking(|| -> io::Result<Option<Event>> {
            if event::poll(Duration::from_millis(100))? {
                event::read().map(Some)
            } else {
                Ok(None)
            }
        })
        .await
        .map_err(io::Error::other)??;
        let action = match event {
            Some(Event::Key(key)) if key.kind != KeyEventKind::Release => line.key(key, history),
            Some(Event::Paste(text)) => {
                line.paste(&text);
                Action::Edited
            }
            Some(Event::Resize(..)) => Action::Edited,
            _ => continue,
        };
        match action {
            Action::Submit(text) => {
                finish(&line, prompt_width, row)?;
                return Ok(Some(text));
            }
            Action::Cancel => {
                finish(&line, prompt_width, row)?;
                return Ok(None);
            }
            Action::Edited => row = draw(&line, prompt_width, row)?,
            Action::Nothing => {}
        }
    }
}

/// Writes the message again after the prompt and puts the cursor in place; returns the cursor's row,
/// counted from the prompt's row. `row` is where the cursor was.
fn draw(line: &Line, prompt_width: usize, row: usize) -> io::Result<usize> {
    let width = usize::from(terminal::size()?.0.max(2));
    let prompt_width = prompt_width.min(width - 1);
    let positions = layout(&line.chars, prompt_width, width);
    let mut out = io::stdout().lock();
    if row > 0 {
        queue!(out, cursor::MoveUp(row as u16))?;
    }
    queue!(
        out,
        cursor::MoveToColumn(prompt_width as u16),
        terminal::Clear(terminal::ClearType::FromCursorDown)
    )?;
    let mut text = String::new();
    for c in &line.chars {
        if *c == '\n' {
            text.push_str("\r\n");
            text.push_str(INDENT);
        } else {
            text.push(*c);
        }
    }
    write!(out, "{text}")?;
    let end = *positions.last().unwrap();
    // At a full row's end the terminal waits to wrap: go to the next row's start ourselves.
    if end.1 >= width {
        write!(out, "\r\n")?;
    }
    let end = shown(end, width);
    let (cursor_row, cursor_column) = shown(positions[line.cursor], width);
    if end.0 > cursor_row {
        queue!(out, cursor::MoveUp((end.0 - cursor_row) as u16))?;
    }
    queue!(out, cursor::MoveToColumn(cursor_column as u16))?;
    out.flush()?;
    Ok(cursor_row)
}

/// Leaves the cursor on a new row after the message, as Enter does in a plain terminal.
fn finish(line: &Line, prompt_width: usize, row: usize) -> io::Result<()> {
    let width = usize::from(terminal::size()?.0.max(2));
    let positions = layout(&line.chars, prompt_width.min(width - 1), width);
    let last_row = positions.last().unwrap().0;
    let mut out = io::stdout().lock();
    if last_row > row {
        queue!(out, cursor::MoveDown((last_row - row) as u16))?;
    }
    write!(out, "\r\n")?;
    out.flush()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn press(
        line: &mut Line,
        code: KeyCode,
        modifiers: KeyModifiers,
        history: &[String],
    ) -> Action {
        line.key(KeyEvent::new(code, modifiers), history)
    }

    fn typed(text: &str) -> Line {
        let mut line = Line::default();
        for c in text.chars() {
            press(&mut line, KeyCode::Char(c), KeyModifiers::NONE, &[]);
        }
        line
    }

    #[test]
    fn arrows_move_and_typing_inserts_at_the_cursor() {
        let mut line = typed("helo");
        press(&mut line, KeyCode::Left, KeyModifiers::NONE, &[]);
        press(&mut line, KeyCode::Char('l'), KeyModifiers::NONE, &[]);
        assert_eq!(line.text(), "hello");
        press(&mut line, KeyCode::Home, KeyModifiers::NONE, &[]);
        press(&mut line, KeyCode::Delete, KeyModifiers::NONE, &[]);
        press(&mut line, KeyCode::End, KeyModifiers::NONE, &[]);
        press(&mut line, KeyCode::Backspace, KeyModifiers::NONE, &[]);
        assert_eq!(line.text(), "ell");
    }

    #[test]
    fn words_and_line_ends() {
        let mut line = typed("run the tests now");
        press(&mut line, KeyCode::Left, KeyModifiers::ALT, &[]);
        assert_eq!(line.cursor, 14);
        press(&mut line, KeyCode::Char('w'), KeyModifiers::CONTROL, &[]);
        assert_eq!(line.text(), "run the now");
        press(&mut line, KeyCode::Char('k'), KeyModifiers::CONTROL, &[]);
        assert_eq!(line.text(), "run the ");
        press(&mut line, KeyCode::Char('a'), KeyModifiers::CONTROL, &[]);
        press(&mut line, KeyCode::Right, KeyModifiers::CONTROL, &[]);
        press(&mut line, KeyCode::Char('u'), KeyModifiers::CONTROL, &[]);
        assert_eq!(line.text(), " the ");
    }

    #[test]
    fn history_recalls_older_messages_and_returns_to_the_typed_one() {
        let history = vec!["first".to_owned(), "second".to_owned()];
        let mut line = typed("draft");
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        assert_eq!(line.text(), "second");
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        assert_eq!(line.text(), "first");
        press(&mut line, KeyCode::Down, KeyModifiers::NONE, &history);
        assert_eq!(line.text(), "second");
        press(&mut line, KeyCode::Down, KeyModifiers::NONE, &history);
        assert_eq!(line.text(), "draft");
    }

    #[test]
    fn enter_submits_and_control_keys_end_the_input() {
        let mut line = typed("hi");
        assert_eq!(
            press(&mut line, KeyCode::Enter, KeyModifiers::NONE, &[]),
            Action::Submit("hi".into())
        );
        assert_eq!(
            press(&mut line, KeyCode::Char('c'), KeyModifiers::CONTROL, &[]),
            Action::Cancel
        );
        assert_eq!(
            press(
                &mut Line::default(),
                KeyCode::Char('d'),
                KeyModifiers::CONTROL,
                &[]
            ),
            Action::Cancel
        );
        assert_eq!(
            press(&mut line, KeyCode::Char('x'), KeyModifiers::CONTROL, &[]),
            Action::Nothing
        );
    }

    #[test]
    fn several_lines_from_new_line_keys_backslash_and_paste() {
        let mut line = typed("one");
        press(&mut line, KeyCode::Enter, KeyModifiers::SHIFT, &[]);
        line.paste("two\r\nthree");
        press(&mut line, KeyCode::Enter, KeyModifiers::ALT, &[]);
        for c in "four\\".chars() {
            press(&mut line, KeyCode::Char(c), KeyModifiers::NONE, &[]);
        }
        assert_eq!(
            press(&mut line, KeyCode::Enter, KeyModifiers::NONE, &[]),
            Action::Edited
        );
        press(&mut line, KeyCode::Char('j'), KeyModifiers::CONTROL, &[]);
        assert_eq!(
            press(&mut line, KeyCode::Enter, KeyModifiers::NONE, &[]),
            Action::Submit("one\ntwo\nthree\nfour\n\n".into())
        );
    }

    #[test]
    fn up_and_down_move_between_lines_before_the_history() {
        let history = vec!["old".to_owned()];
        let mut line = typed("first line");
        press(&mut line, KeyCode::Enter, KeyModifiers::SHIFT, &[]);
        for c in "ab".chars() {
            press(&mut line, KeyCode::Char(c), KeyModifiers::NONE, &[]);
        }
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        assert_eq!(line.cursor, 2);
        press(&mut line, KeyCode::End, KeyModifiers::NONE, &history);
        assert_eq!(line.cursor, 10);
        press(&mut line, KeyCode::Down, KeyModifiers::NONE, &history);
        assert_eq!(line.cursor, 13);
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        press(&mut line, KeyCode::Up, KeyModifiers::NONE, &history);
        assert_eq!(line.text(), "old");
    }

    #[test]
    fn the_layout_follows_wraps_and_new_lines() {
        // a 10-column terminal, a 2-column prompt
        let chars: Vec<char> = "12345678\nab".chars().collect();
        let positions = layout(&chars, 2, 10);
        assert_eq!(positions[8], (0, 10)); // the first row is full
        assert_eq!(shown(positions[8], 10), (1, 0));
        assert_eq!(positions[9], (1, 2)); // after the new line, under the text
        assert_eq!(*positions.last().unwrap(), (1, 4));
        let wrapped: Vec<char> = "123456789".chars().collect();
        assert_eq!(*layout(&wrapped, 2, 10).last().unwrap(), (1, 1));
    }
}
