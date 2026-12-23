// rust/src/parser.rs
use crate::ast::{Document, Entry, Node};
use crate::errors::{new_error, KilnError};
use crate::lexer::{Lexer, Token, TokenKind};

pub struct Parser {
    tokens: Vec<Token>,
    i: usize,
}

impl Parser {
    pub fn new(src: &str) -> Result<Self, KilnError> {
        let tokens = Lexer::new(src).tokenize()?;
        Ok(Parser { tokens, i: 0 })
    }

    fn peek(&self, n: usize) -> &Token {
        let j = self.i + n;
        if j < self.tokens.len() {
            &self.tokens[j]
        } else {
            self.tokens.last().unwrap()
        }
    }

    fn advance(&mut self) -> Token {
        let tok = self.tokens[self.i].clone();
        self.i += 1;
        tok
    }

    fn expect(&mut self, kind: TokenKind) -> Result<Token, KilnError> {
        let tok = self.peek(0).clone();
        if tok.kind != kind {
            return Err(new_error(tok.line, tok.col,
                format!("expected {:?}, got {:?}", kind, tok.kind)));
        }
        Ok(self.advance())
    }

    fn skip_separators(&mut self) {
        while matches!(self.peek(0).kind, TokenKind::Newline | TokenKind::Comma) {
            self.advance();
        }
    }

    fn take_trailing_comment(&mut self, leading: Option<String>) -> Option<String> {
        let nxt = self.peek(0).clone();
        if nxt.kind == TokenKind::Newline && nxt.comment.is_some() {
            let trailing = nxt.comment.unwrap();
            self.tokens[self.i].comment = None;
            return Some(match leading {
                None => trailing,
                Some(l) => format!("{}\n{}", l, trailing),
            });
        }
        leading
    }

    pub fn parse_document(&mut self) -> Result<Document, KilnError> {
        let mut root_comment: Option<String> = None;
        if self.peek(0).kind == TokenKind::Newline && self.peek(0).comment.is_some() {
            root_comment = self.peek(0).comment.clone();
            self.tokens[self.i].comment = None;
        }
        self.skip_separators();
        if root_comment.is_none() && self.peek(0).comment.is_some() {
            root_comment = self.peek(0).comment.clone();
            self.tokens[self.i].comment = None;
        }
        let entries = self.parse_entries_until(TokenKind::EOF)?;
        self.check_duplicate_keys(&entries, "document")?;
        Ok(Document { entries, comment: root_comment })
    }

    fn parse_entries_until(&mut self, end: TokenKind) -> Result<Vec<Entry>, KilnError> {
        let mut entries = Vec::new();
        while self.peek(0).kind != end {
            self.skip_separators();
            if self.peek(0).kind == end {
                break;
            }
            entries.push(self.parse_entry()?);
        }
        Ok(entries)
    }

    fn parse_entry(&mut self) -> Result<Entry, KilnError> {
        let tok = self.advance();
        let line = tok.line;
        let col = tok.col;
        let mut comment = tok.comment;

        if tok.kind == TokenKind::Include {
            comment = self.take_trailing_comment(comment);
            return Ok(Entry {
                key: String::new(),
                key_style: "bare".into(),
                value: Some(Node::Include { path: tok.str_val, line, col }),
                comment,
                line,
                col,
            });
        }

        if tok.kind != TokenKind::Word && tok.kind != TokenKind::String {
            return Err(new_error(line, col,
                format!("expected key or @include, got {:?}", tok.kind)));
        }

        let (key, style) = if tok.kind == TokenKind::Word {
            (tok.str_val.clone(), "bare".to_string())
        } else {
            (tok.str_val.clone(), tok.style.clone())
        };

        let nxt = self.peek(0).kind.clone();

        if nxt == TokenKind::LBrace || nxt == TokenKind::Anchor {
            let mut anchor: Option<Token> = None;
            if nxt == TokenKind::Anchor {
                let a = self.advance();
                anchor = Some(a);
                if self.peek(0).kind != TokenKind::LBrace {
                    let t = self.peek(0).clone();
                    return Err(new_error(t.line, t.col,
                        "anchored block requires '{' after '&name'"));
                }
            }
            self.expect(TokenKind::LBrace)?;
            let inner = self.parse_entries_until(TokenKind::RBrace)?;
            self.expect(TokenKind::RBrace)?;
            self.check_duplicate_keys(&inner, &format!("block '{}'", key))?;
            let obj = Node::Object { entries: inner, line, col };
            let value = if let Some(a) = anchor {
                Node::Anchor { name: a.str_val, value: Box::new(obj), line: a.line, col: a.col }
            } else {
                obj
            };
            comment = self.take_trailing_comment(comment);
            return Ok(Entry { key, key_style: style, value: Some(value), comment, line, col });
        }

        self.expect(TokenKind::Colon)?;
        let nxt = self.peek(0).kind.clone();
        let value = if matches!(nxt,
            TokenKind::Newline | TokenKind::EOF | TokenKind::RBrace |
            TokenKind::RBracket | TokenKind::Comma)
        {
            Node::Null { line, col }
        } else {
            self.parse_value()?
        };
        comment = self.take_trailing_comment(comment);
        Ok(Entry { key, key_style: style, value: Some(value), comment, line, col })
    }

    fn parse_value(&mut self) -> Result<Node, KilnError> {
        let tok = self.advance();
        let line = tok.line;
        let col = tok.col;
        match tok.kind {
            TokenKind::LBrace => {
                let inner = self.parse_entries_until(TokenKind::RBrace)?;
                self.expect(TokenKind::RBrace)?;
                self.check_duplicate_keys(&inner, "inline object")?;
                Ok(Node::Object { entries: inner, line, col })
            }
            TokenKind::LBracket => {
                let mut items = Vec::new();
                loop {
                    self.skip_separators();
                    if self.peek(0).kind == TokenKind::RBracket {
                        break;
                    }
                    items.push(self.parse_value()?);
                }
                self.expect(TokenKind::RBracket)?;
                Ok(Node::Array { items, line, col })
            }
            TokenKind::String => Ok(Node::String { value: tok.str_val, style: tok.style, line, col }),
            TokenKind::Number => {
                if tok.style == "float" {
                    Ok(Node::Float { value: tok.flt_val, line, col })
                } else {
                    Ok(Node::Int { value: tok.int_val, line, col })
                }
            }
            TokenKind::Bool => Ok(Node::Bool { value: tok.bool_val, line, col }),
            TokenKind::Null => Ok(Node::Null { line, col }),
            TokenKind::Anchor => {
                let val = self.parse_value()?;
                Ok(Node::Anchor { name: tok.str_val, value: Box::new(val), line, col })
            }
            TokenKind::Ref => Ok(Node::Ref { name: tok.str_val, line, col }),
            TokenKind::Word => Ok(Node::String { value: tok.str_val, style: "bare".into(), line, col }),
            _ => Err(new_error(line, col, format!("expected value, got {:?}", tok.kind))),
        }
    }

    fn check_duplicate_keys(&self, entries: &[Entry], scope: &str) -> Result<(), KilnError> {
        let mut seen = std::collections::HashSet::new();
        for e in entries {
            if e.key.is_empty() {
                continue;
            }
            if !seen.insert(e.key.clone()) {
                return Err(new_error(e.line, e.col,
                    format!("duplicate key '{}' in {}", e.key, scope)));
            }
        }
        Ok(())
    }
}