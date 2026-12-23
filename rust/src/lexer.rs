// rust/src/lexer.rs
use crate::errors::{new_error, KilnError};

#[derive(Debug, Clone, PartialEq)]
pub enum TokenKind {
    Word, String, Number, Bool, Null,
    Anchor, Ref, Include,
    LBrace, RBrace, LBracket, RBracket, Colon, Comma, Newline,
    EOF,
}

#[derive(Debug, Clone)]
pub struct Token {
    pub kind: TokenKind,
    pub str_val: String,
    pub int_val: i64,
    pub flt_val: f64,
    pub bool_val: bool,
    pub style: String,
    pub line: usize,
    pub col: usize,
    pub comment: Option<String>,
}

pub struct Lexer {
    src: Vec<char>,
    pos: usize,
    line: usize,
    col: usize,
    last_comment: Option<String>,
}

fn is_bare_start(c: char) -> bool {
    c.is_ascii_alphabetic() || c == '_' || c == '$'
}

fn is_bare_cont(c: char) -> bool {
    is_bare_start(c) || c.is_ascii_digit() || c == '.' || c == '-' || c == '/'
}

impl Lexer {
    pub fn new(src: &str) -> Self {
        Lexer {
            src: src.chars().collect(),
            pos: 0,
            line: 1,
            col: 1,
            last_comment: None,
        }
    }

    fn peek(&self, offset: usize) -> char {
        *self.src.get(self.pos + offset).unwrap_or(&'\0')
    }

    fn advance(&mut self) -> char {
        let c = self.peek(0);
        self.pos += 1;
        if c == '\n' {
            self.line += 1;
            self.col = 1;
        } else {
            self.col += 1;
        }
        c
    }

    fn error(&self, msg: impl Into<String>) -> KilnError {
        new_error(self.line, self.col, msg)
    }

    fn skip_ws_and_comments(&mut self) -> Result<(), KilnError> {
        loop {
            let c = self.peek(0);
            if c == ' ' || c == '\t' || c == '\r' {
                self.advance();
            } else if c == '>' && self.peek(1) == '>' {
                self.read_comment()?;
            } else {
                return Ok(());
            }
        }
    }

    fn read_comment(&mut self) -> Result<(), KilnError> {
        let sl = self.line;
        let sc = self.col;
        self.advance();
        self.advance();
        let mut buf = String::new();
        while self.pos < self.src.len() {
            if self.peek(0) == '<' && self.peek(1) == '<' {
                self.advance();
                self.advance();
                let text = buf.trim().to_string();
                self.last_comment = Some(match self.last_comment.take() {
                    None => text,
                    Some(prev) => format!("{}\n{}", prev, text),
                });
                return Ok(());
            }
            buf.push(self.advance());
        }
        Err(new_error(sl, sc, "unterminated comment"))
    }

    pub fn tokenize(&mut self) -> Result<Vec<Token>, KilnError> {
        let mut tokens = Vec::new();
        loop {
            self.skip_ws_and_comments()?;
            if self.pos >= self.src.len() {
                tokens.push(Token {
                    kind: TokenKind::EOF,
                    str_val: String::new(),
                    int_val: 0,
                    flt_val: 0.0,
                    bool_val: false,
                    style: String::new(),
                    line: self.line,
                    col: self.col,
                    comment: None,
                });
                return Ok(tokens);
            }
            let c = self.peek(0);
            let line = self.line;
            let col = self.col;
            if c == '\n' {
                self.advance();
                tokens.push(Token {
                    kind: TokenKind::Newline,
                    str_val: "\n".into(),
                    int_val: 0,
                    flt_val: 0.0,
                    bool_val: false,
                    style: String::new(),
                    line,
                    col,
                    comment: self.last_comment.take(),
                });
                continue;
            }
            let mut tok = self.next_token()?;
            tok.comment = self.last_comment.take();
            tokens.push(tok);
        }
    }

    fn empty_token(&self, kind: TokenKind, line: usize, col: usize) -> Token {
        Token {
            kind,
            str_val: String::new(),
            int_val: 0,
            flt_val: 0.0,
            bool_val: false,
            style: String::new(),
            line,
            col,
            comment: None,
        }
    }

    fn next_token(&mut self) -> Result<Token, KilnError> {
        let c = self.peek(0);
        let line = self.line;
        let col = self.col;

        match c {
            '{' => { self.advance(); return Ok(self.empty_token(TokenKind::LBrace, line, col)); }
            '}' => { self.advance(); return Ok(self.empty_token(TokenKind::RBrace, line, col)); }
            '[' => { self.advance(); return Ok(self.empty_token(TokenKind::LBracket, line, col)); }
            ']' => { self.advance(); return Ok(self.empty_token(TokenKind::RBracket, line, col)); }
            ':' => { self.advance(); return Ok(self.empty_token(TokenKind::Colon, line, col)); }
            ',' => { self.advance(); return Ok(self.empty_token(TokenKind::Comma, line, col)); }
            '&' => {
                self.advance();
                let name = self.read_bare_word();
                if name.is_empty() {
                    return Err(new_error(line, col, "expected anchor name"));
                }
                let mut t = self.empty_token(TokenKind::Anchor, line, col);
                t.str_val = name;
                return Ok(t);
            }
            '*' => {
                self.advance();
                let name = self.read_bare_word();
                if name.is_empty() {
                    return Err(new_error(line, col, "expected reference name"));
                }
                let mut t = self.empty_token(TokenKind::Ref, line, col);
                t.str_val = name;
                return Ok(t);
            }
            '@' => {
                self.advance();
                let word = self.read_bare_word();
                if word != "include" {
                    return Err(new_error(line, col, format!("unknown directive '@{}'", word)));
                }
                self.skip_ws_and_comments()?;
                let q = self.peek(0);
                if q != '"' && q != '\'' {
                    return Err(new_error(self.line, self.col, "@include expects a quoted path"));
                }
                let (s, _) = self.read_simple_string(q)?;
                let mut t = self.empty_token(TokenKind::Include, line, col);
                t.str_val = s;
                return Ok(t);
            }
            '"' => {
                if self.peek(1) == '"' && self.peek(2) == '"' {
                    let s = self.read_triple_string()?;
                    let mut t = self.empty_token(TokenKind::String, line, col);
                    t.str_val = s;
                    t.style = "\"\"\"".into();
                    return Ok(t);
                }
                let (s, _) = self.read_simple_string('"')?;
                let mut t = self.empty_token(TokenKind::String, line, col);
                t.str_val = s;
                t.style = "\"".into();
                return Ok(t);
            }
            '\'' => {
                let (s, _) = self.read_simple_string('\'')?;
                let mut t = self.empty_token(TokenKind::String, line, col);
                t.str_val = s;
                t.style = "'".into();
                return Ok(t);
            }
            '`' => {
                let s = self.read_raw_string()?;
                let mut t = self.empty_token(TokenKind::String, line, col);
                t.str_val = s;
                t.style = "`".into();
                return Ok(t);
            }
            _ => {}
        }

        if c == '+' || c == '-' || c.is_ascii_digit() {
            return self.read_number();
        }

        if is_bare_start(c) || c.is_ascii_alphabetic() {
            let word = self.read_bare_word();
            match word.as_str() {
                "true" => {
                    let mut t = self.empty_token(TokenKind::Bool, line, col);
                    t.bool_val = true;
                    return Ok(t);
                }
                "false" => {
                    let mut t = self.empty_token(TokenKind::Bool, line, col);
                    t.bool_val = false;
                    return Ok(t);
                }
                "null" => return Ok(self.empty_token(TokenKind::Null, line, col)),
                _ => {
                    let mut t = self.empty_token(TokenKind::Word, line, col);
                    t.str_val = word;
                    return Ok(t);
                }
            }
        }

        Err(new_error(line, col, format!("unexpected character '{}'", c)))
    }

    fn read_bare_word(&mut self) -> String {
        let mut sb = String::new();
        while self.pos < self.src.len() {
            let c = self.peek(0);
            if c == '$' && self.peek(1) == '{' {
                sb.push(self.advance());
                sb.push(self.advance());
                while self.pos < self.src.len() && self.peek(0) != '}' {
                    sb.push(self.advance());
                }
                if self.pos < self.src.len() {
                    sb.push(self.advance());
                }
                continue;
            }
            if is_bare_cont(c) {
                sb.push(self.advance());
            } else {
                break;
            }
        }
        sb
    }

    fn read_simple_string(&mut self, quote: char) -> Result<(String, String), KilnError> {
        let line = self.line;
        let col = self.col;
        self.advance();
        let mut sb = String::new();
        while self.pos < self.src.len() {
            let c = self.peek(0);
            if c == quote {
                self.advance();
                return Ok((sb, quote.to_string()));
            }
            if c == '\\' {
                self.advance();
                sb.push_str(&self.read_escape()?);
            } else {
                sb.push(self.advance());
            }
        }
        Err(new_error(line, col, "unterminated string"))
    }

    fn read_triple_string(&mut self) -> Result<String, KilnError> {
        let line = self.line;
        let col = self.col;
        for _ in 0..3 {
            self.advance();
        }
        let mut sb = String::new();
        while self.pos < self.src.len() {
            if self.peek(0) == '"' && self.peek(1) == '"' && self.peek(2) == '"' {
                for _ in 0..3 {
                    self.advance();
                }
                return Ok(sb);
            }
            if self.peek(0) == '\\' {
                self.advance();
                sb.push_str(&self.read_escape()?);
            } else {
                sb.push(self.advance());
            }
        }
        Err(new_error(line, col, "unterminated triple string"))
    }

    fn read_raw_string(&mut self) -> Result<String, KilnError> {
        let line = self.line;
        let col = self.col;
        self.advance();
        let mut sb = String::new();
        while self.pos < self.src.len() {
            if self.peek(0) == '`' {
                self.advance();
                return Ok(sb);
            }
            sb.push(self.advance());
        }
        Err(new_error(line, col, "unterminated raw string"))
    }

    fn read_escape(&mut self) -> Result<String, KilnError> {
        let c = self.peek(0);
        match c {
            'n' => { self.advance(); Ok("\n".into()) }
            't' => { self.advance(); Ok("\t".into()) }
            'r' => { self.advance(); Ok("\r".into()) }
            'b' => { self.advance(); Ok("\u{0008}".into()) }
            'f' => { self.advance(); Ok("\u{000C}".into()) }
            '"' => { self.advance(); Ok("\"".into()) }
            '\'' => { self.advance(); Ok("'".into()) }
            '\\' => { self.advance(); Ok("\\".into()) }
            'u' => {
                self.advance();
                if self.peek(0) == '{' {
                    self.advance();
                    let mut hex = String::new();
                    while self.pos < self.src.len() && self.peek(0) != '}' {
                        hex.push(self.advance());
                    }
                    if self.pos >= self.src.len() {
                        return Err(self.error("unterminated \\u{...} escape"));
                    }
                    self.advance();
                    let cp = u32::from_str_radix(&hex, 16)
                        .map_err(|_| self.error("invalid \\u{...} escape"))?;
                    let ch = char::from_u32(cp)
                        .ok_or_else(|| self.error("invalid \\u{...} escape"))?;
                    return Ok(ch.to_string());
                }
                let mut hex = String::new();
                for _ in 0..4 {
                    if self.pos >= self.src.len() {
                        return Err(self.error("truncated \\u escape"));
                    }
                    hex.push(self.advance());
                }
                let cp = u32::from_str_radix(&hex, 16)
                    .map_err(|_| self.error("invalid \\u escape"))?;
                let ch = char::from_u32(cp)
                    .ok_or_else(|| self.error("invalid \\u escape"))?;
                Ok(ch.to_string())
            }
            _ => Err(self.error(format!("unknown escape '\\{}'", c))),
        }
    }

    fn read_number(&mut self) -> Result<Token, KilnError> {
        let line = self.line;
        let col = self.col;
        let mut sb = String::new();
        if self.peek(0) == '+' || self.peek(0) == '-' {
            sb.push(self.advance());
        }

        if self.peek(0) == '0' && (self.peek(1) == 'x' || self.peek(1) == 'X') {
            sb.push(self.advance());
            sb.push(self.advance());
            for _ in 0.. {
                let c = self.peek(0);
                if c.is_ascii_hexdigit() || c == '_' {
                    sb.push(self.advance());
                } else {
                    break;
                }
            }
            let text = sb.replace('_', "");
            let neg = text.starts_with('-');
            let body = text.trim_start_matches(['-', '+']);
            let body = &body[2..];
            let n = i64::from_str_radix(body, 16)
                .map_err(|_| new_error(line, col, format!("invalid hex number '{}'", text)))?;
            let n = if neg { -n } else { n };
            let mut t = self.empty_token(TokenKind::Number, line, col);
            t.int_val = n;
            t.style = "int".into();
            return Ok(t);
        }

        if self.peek(0) == '0' && (self.peek(1) == 'b' || self.peek(1) == 'B') {
            sb.push(self.advance());
            sb.push(self.advance());
            for _ in 0.. {
                let c = self.peek(0);
                if c == '0' || c == '1' || c == '_' {
                    sb.push(self.advance());
                } else {
                    break;
                }
            }
            let text = sb.replace('_', "");
            let neg = text.starts_with('-');
            let body = text.trim_start_matches(['-', '+']);
            let body = &body[2..];
            let n = i64::from_str_radix(body, 2)
                .map_err(|_| new_error(line, col, format!("invalid binary number '{}'", text)))?;
            let n = if neg { -n } else { n };
            let mut t = self.empty_token(TokenKind::Number, line, col);
            t.int_val = n;
            t.style = "int".into();
            return Ok(t);
        }

        for _ in 0.. {
            let c = self.peek(0);
            if c.is_ascii_digit() || c == '_' {
                sb.push(self.advance());
            } else {
                break;
            }
        }

        let mut is_float = false;
        if self.peek(0) == '.' {
            is_float = true;
            sb.push(self.advance());
            for _ in 0.. {
                let c = self.peek(0);
                if c.is_ascii_digit() || c == '_' {
                    sb.push(self.advance());
                } else {
                    break;
                }
            }
        }
        if self.peek(0) == 'e' || self.peek(0) == 'E' {
            is_float = true;
            sb.push(self.advance());
            if self.peek(0) == '+' || self.peek(0) == '-' {
                sb.push(self.advance());
            }
            if !self.peek(0).is_ascii_digit() {
                return Err(new_error(line, col, "expected exponent digits"));
            }
            for _ in 0.. {
                let c = self.peek(0);
                if c.is_ascii_digit() {
                    sb.push(self.advance());
                } else {
                    break;
                }
            }
        }

        let text = sb.replace('_', "");
        if is_float {
            let f: f64 = text.parse()
                .map_err(|_| new_error(line, col, format!("invalid number '{}'", text)))?;
            let mut t = self.empty_token(TokenKind::Number, line, col);
            t.flt_val = f;
            t.style = "float".into();
            Ok(t)
        } else {
            let n: i64 = text.parse()
                .map_err(|_| new_error(line, col, format!("invalid number '{}'", text)))?;
            let mut t = self.empty_token(TokenKind::Number, line, col);
            t.int_val = n;
            t.style = "int".into();
            Ok(t)
        }
    }
}