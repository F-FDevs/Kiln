// rust/src/lib.rs
pub mod ast;
pub mod errors;
pub mod lexer;
pub mod parser;
pub mod resolve;
pub mod serialize;

use std::fs;
use std::path::Path;

pub use ast::{Document, Entry, Node, Value};
pub use errors::KilnError;

use parser::Parser;
use resolve::resolve;
use serialize::serialize;

pub fn loads(src: &str, base_dir: &str, as_value: bool, env: bool) -> Result<Document, KilnError> {
    let doc = Parser::new(src)?.parse_document()?;
    let doc = resolve(doc, base_dir, env)?;
    if as_value {
        // Caller can call doc.to_value(); we still return the Document.
        let _ = doc.to_value();
    }
    Ok(doc)
}

pub fn loads_value(src: &str, base_dir: &str, env: bool) -> Result<Value, KilnError> {
    let doc = loads(src, base_dir, false, env)?;
    Ok(doc.to_value())
}

pub fn dumps(doc: &Document) -> String {
    serialize(doc)
}

pub fn load_file(path: &str, env: bool) -> Result<Document, KilnError> {
    let p = if path.is_empty() {
        "config.kl".to_string()
    } else {
        let p = Path::new(path);
        if p.is_dir() {
            p.join("config.kl").to_string_lossy().to_string()
        } else {
            path.to_string()
        }
    };
    let src = fs::read_to_string(&p).map_err(|e| KilnError {
        line: 0, col: 0, msg: format!("cannot read {}: {}", p, e),
    })?;
    let base_dir = Path::new(&p).parent()
        .map(|x| x.to_string_lossy().to_string())
        .unwrap_or_else(|| ".".to_string());
    let base_dir = if base_dir.is_empty() { ".".to_string() } else { base_dir };
    loads(&src, &base_dir, false, env)
}

pub fn dump_file(doc: &Document, path: &str) -> Result<(), KilnError> {
    fs::write(path, dumps(doc)).map_err(|e| KilnError {
        line: 0, col: 0, msg: format!("cannot write {}: {}", path, e),
    })
}