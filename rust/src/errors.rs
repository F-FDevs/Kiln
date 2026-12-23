// rust/src/errors.rs
use std::fmt;

#[derive(Debug, Clone)]
pub struct KilnError {
    pub line: usize,
    pub col: usize,
    pub msg: String,
}

impl fmt::Display for KilnError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "line {}, col {}: {}", self.line, self.col, self.msg)
    }
}

impl std::error::Error for KilnError {}

pub fn new_error(line: usize, col: usize, msg: impl Into<String>) -> KilnError {
    KilnError { line, col, msg: msg.into() }
}