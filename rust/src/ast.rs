// rust/src/ast.rs
use crate::errors::KilnError;

#[derive(Debug, Clone, PartialEq)]
pub struct Entry {
    pub key: String,
    pub key_style: String,
    pub value: Option<Node>,
    pub comment: Option<String>,
    pub line: usize,
    pub col: usize,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Document {
    pub entries: Vec<Entry>,
    pub comment: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Node {
    String { value: String, style: String, line: usize, col: usize },
    Int { value: i64, line: usize, col: usize },
    Float { value: f64, line: usize, col: usize },
    Bool { value: bool, line: usize, col: usize },
    Null { line: usize, col: usize },
    Array { items: Vec<Node>, line: usize, col: usize },
    Object { entries: Vec<Entry>, line: usize, col: usize },
    Anchor { name: String, value: Box<Node>, line: usize, col: usize },
    Ref { name: String, line: usize, col: usize },
    Include { path: String, line: usize, col: usize },
}

#[derive(Debug, Clone, PartialEq)]
pub enum Value {
    Null,
    Bool(bool),
    Int(i64),
    Float(f64),
    String(String),
    Array(Vec<Value>),
    Object(Vec<(String, Value)>),
}

impl Document {
    pub fn to_value(&self) -> Value {
        Value::Object(
            self.entries
                .iter()
                .filter(|e| !e.key.is_empty())
                .map(|e| (e.key.clone(), node_to_value(e.value.as_ref())))
                .collect(),
        )
    }
}

pub fn node_to_value(node: Option<&Node>) -> Value {
    match node {
        None => Value::Null,
        Some(n) => match n {
            Node::String { value, .. } => Value::String(value.clone()),
            Node::Int { value, .. } => Value::Int(*value),
            Node::Float { value, .. } => Value::Float(*value),
            Node::Bool { value, .. } => Value::Bool(*value),
            Node::Null { .. } => Value::Null,
            Node::Array { items, .. } => {
                Value::Array(items.iter().map(|x| node_to_value(Some(x))).collect())
            }
            Node::Object { entries, .. } => Value::Object(
                entries.iter().map(|e| (e.key.clone(), node_to_value(e.value.as_ref()))).collect(),
            ),
            Node::Anchor { value, .. } => node_to_value(Some(value)),
            Node::Ref { name, line, col } => {
                // Resolution should have replaced all refs; this is a safety net.
                let _ = (name, line, col);
                Value::Null
            }
            Node::Include { .. } => Value::Null,
        },
    }
}

pub fn _unused_error_ref() -> KilnError {
    KilnError { line: 0, col: 0, msg: String::new() }
}