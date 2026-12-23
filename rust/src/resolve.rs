// rust/src/resolve.rs
use std::collections::{HashMap, HashSet};
use std::fs;
use std::path::Path;

use crate::ast::{Document, Entry, Node};
use crate::errors::{new_error, KilnError};
use crate::parser::Parser;

pub fn resolve(mut doc: Document, base_dir: &str, env: bool) -> Result<Document, KilnError> {
    doc = expand_includes(&doc, base_dir, &HashSet::new())?;
    let mut anchors: HashMap<String, Node> = HashMap::new();
    collect_anchors(&doc.entries, &mut anchors)?;
    resolve_anchors(&mut anchors)?;
    doc = replace_refs_doc(&doc, &anchors)?;
    if env {
        doc = expand_env_doc(&doc);
    }
    check_duplicates(&doc.entries, "document")?;
    Ok(doc)
}

fn expand_includes(doc: &Document, base_dir: &str, seen: &HashSet<String>) -> Result<Document, KilnError> {
    let mut out: Vec<Entry> = Vec::new();
    let mut doc_comment = doc.comment.clone();
    for e in &doc.entries {
        if let Some(Node::Include { path, line, col }) = &e.value {
            let full = Path::new(base_dir).join(path);
            if !full.is_file() {
                return Err(new_error(*line, *col,
                    format!("include not found: {}", full.display())));
            }
            let real = fs::canonicalize(&full)
                .map_err(|_| new_error(*line, *col,
                    format!("include not found: {}", full.display())))?
                .to_string_lossy().to_string();
            if seen.contains(&real) {
                return Err(new_error(*line, *col,
                    format!("include cycle detected: {}", path)));
            }
            let src = fs::read_to_string(&full)
                .map_err(|_| new_error(*line, *col,
                    format!("include not found: {}", full.display())))?;
            let mut sub = Parser::new(&src)?.parse_document()?;
            let next_dir = full.parent().unwrap_or(Path::new(".")).to_string_lossy().to_string();
            let mut next_seen = seen.clone();
            next_seen.insert(real);
            sub = expand_includes(&sub, &next_dir, &next_seen)?;
            if let Some(c) = &e.comment {
                if let Some(first) = sub.entries.first_mut() {
                    first.comment = Some(match &first.comment {
                        None => c.clone(),
                        Some(existing) => format!("{}\n{}", c, existing),
                    });
                } else {
                    doc_comment = Some(match doc_comment {
                        None => c.clone(),
                        Some(existing) => format!("{}\n{}", c, existing),
                    });
                }
            }
            out.extend(sub.entries);
        } else {
            let mut new_e = e.clone();
            expand_includes_in_value(&mut new_e.value, base_dir, seen)?;
            out.push(new_e);
        }
    }
    Ok(Document { entries: out, comment: doc_comment })
}

fn expand_includes_in_value(v: &mut Option<Node>, base_dir: &str, seen: &HashSet<String>) -> Result<(), KilnError> {
    if let Some(node) = v {
        match node {
            Node::Object { entries, .. } => {
                let sub = Document { entries: entries.clone(), comment: None };
                let expanded = expand_includes(&sub, base_dir, seen)?;
                *entries = expanded.entries;
            }
            Node::Array { items, .. } => {
                for item in items.iter_mut() {
                    let mut opt = Some(item.clone());
                    expand_includes_in_value(&mut opt, base_dir, seen)?;
                    *item = opt.unwrap();
                }
            }
            Node::Anchor { value, .. } => {
                let mut opt = Some((**value).clone());
                expand_includes_in_value(&mut opt, base_dir, seen)?;
                **value = opt.unwrap();
            }
            _ => {}
        }
    }
    Ok(())
}

fn collect_anchors(entries: &[Entry], anchors: &mut HashMap<String, Node>) -> Result<(), KilnError> {
    for e in entries {
        if let Some(v) = &e.value {
            collect_anchors_value(v, anchors)?;
        }
    }
    Ok(())
}

fn collect_anchors_value(v: &Node, anchors: &mut HashMap<String, Node>) -> Result<(), KilnError> {
    match v {
        Node::Anchor { name, value, line, col } => {
            if anchors.contains_key(name) {
                return Err(new_error(*line, *col, format!("duplicate anchor &{}", name)));
            }
            anchors.insert(name.clone(), (**value).clone());
            collect_anchors_value(value, anchors)
        }
        Node::Object { entries, .. } => collect_anchors(entries, anchors),
        Node::Array { items, .. } => {
            for item in items {
                collect_anchors_value(item, anchors)?;
            }
            Ok(())
        }
        _ => Ok(()),
    }
}

fn resolve_anchors(anchors: &mut HashMap<String, Node>) -> Result<(), KilnError> {
    let names: Vec<String> = anchors.keys().cloned().collect();
    for _ in 0..=names.len() {
        let mut changed = false;
        for name in &names {
            let val = anchors.get(name).unwrap().clone();
            if has_ref(&val) {
                let resolved = replace_refs(&val, anchors, 0, 0)?;
                anchors.insert(name.clone(), resolved);
                changed = true;
            }
        }
        if !changed {
            return Ok(());
        }
    }
    Err(new_error(0, 0, "anchor reference cycle"))
}

fn has_ref(v: &Node) -> bool {
    match v {
        Node::Ref { .. } => true,
        Node::Anchor { value, .. } => has_ref(value),
        Node::Object { entries, .. } => entries.iter().any(|e| {
            e.value.as_ref().map_or(false, has_ref)
        }),
        Node::Array { items, .. } => items.iter().any(has_ref),
        _ => false,
    }
}

fn replace_refs_doc(doc: &Document, anchors: &HashMap<String, Node>) -> Result<Document, KilnError> {
    let mut entries = Vec::with_capacity(doc.entries.len());
    for e in &doc.entries {
        let mut new_e = e.clone();
        if let Some(v) = &e.value {
            new_e.value = Some(replace_refs(v, anchors, e.line, e.col)?);
        }
        entries.push(new_e);
    }
    Ok(Document { entries, comment: doc.comment.clone() })
}

fn replace_refs(v: &Node, anchors: &HashMap<String, Node>, line: usize, col: usize) -> Result<Node, KilnError> {
    match v {
        Node::Ref { name, .. } => {
            match anchors.get(name) {
                Some(target) => Ok(target.clone()),
                None => Err(new_error(line, col, format!("undefined anchor *{}", name))),
            }
        }
        Node::Anchor { name, value, line: l, col: c } => {
            Ok(Node::Anchor {
                name: name.clone(),
                value: Box::new(replace_refs(value, anchors, *l, *c)?),
                line: *l,
                col: *c,
            })
        }
        Node::Object { entries, line: l, col: c } => {
            let mut new_entries = Vec::with_capacity(entries.len());
            for e in entries {
                let mut new_e = e.clone();
                if let Some(ev) = &e.value {
                    new_e.value = Some(replace_refs(ev, anchors, e.line, e.col)?);
                }
                new_entries.push(new_e);
            }
            Ok(Node::Object { entries: new_entries, line: *l, col: *c })
        }
        Node::Array { items, line: l, col: c } => {
            let mut new_items = Vec::with_capacity(items.len());
            for item in items {
                new_items.push(replace_refs(item, anchors, line, col)?);
            }
            Ok(Node::Array { items: new_items, line: *l, col: *c })
        }
        other => Ok(other.clone()),
    }
}

fn check_duplicates(entries: &[Entry], scope: &str) -> Result<(), KilnError> {
    let mut seen = HashSet::new();
    for e in entries {
        if e.key.is_empty() {
            continue;
        }
        if !seen.insert(e.key.clone()) {
            return Err(new_error(e.line, e.col,
                format!("duplicate key '{}' in {}", e.key, scope)));
        }
        match &e.value {
            Some(Node::Object { entries: inner, .. }) => {
                check_duplicates(inner, &format!("block '{}'", e.key))?;
            }
            Some(Node::Anchor { value, .. }) => {
                if let Node::Object { entries: inner, .. } = value.as_ref() {
                    check_duplicates(inner, &format!("block '{}'", e.key))?;
                }
            }
            _ => {}
        }
    }
    Ok(())
}

fn expand_env_doc(doc: &Document) -> Document {
    let entries = doc.entries.iter().map(|e| {
        let mut new_e = e.clone();
        if let Some(v) = &e.value {
            new_e.value = Some(expand_env(v));
        }
        new_e
    }).collect();
    Document { entries, comment: doc.comment.clone() }
}

fn expand_env(v: &Node) -> Node {
    match v {
        Node::String { value, style, line, col } => {
            if style == "`" {
                return v.clone();
            }
            Node::String { value: expand_env_str(value), style: style.clone(), line: *line, col: *col }
        }
        Node::Object { entries, line, col } => {
            let new_entries = entries.iter().map(|e| {
                let mut new_e = e.clone();
                if let Some(ev) = &e.value {
                    new_e.value = Some(expand_env(ev));
                }
                new_e
            }).collect();
            Node::Object { entries: new_entries, line: *line, col: *col }
        }
        Node::Array { items, line, col } => {
            Node::Array { items: items.iter().map(expand_env).collect(), line: *line, col: *col }
        }
        Node::Anchor { name, value, line, col } => {
            Node::Anchor { name: name.clone(), value: Box::new(expand_env(value)), line: *line, col: *col }
        }
        other => other.clone(),
    }
}

fn expand_env_str(s: &str) -> String {
    let chars: Vec<char> = s.chars().collect();
    let mut out = String::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if c == '$' && i + 1 < chars.len() && chars[i + 1] == '$' {
            out.push('$');
            i += 2;
        } else if c == '$' && i + 1 < chars.len() && chars[i + 1] == '{' {
            let mut j = i + 2;
            while j < chars.len() && chars[j] != '}' {
                j += 1;
            }
            if j < chars.len() {
                let name: String = chars[i + 2..j].iter().collect();
                out.push_str(&std::env::var(name).unwrap_or_default());
                i = j + 1;
            } else {
                out.push(c);
                i += 1;
            }
        } else if c == '$' && i + 1 < chars.len() && (chars[i + 1].is_alphanumeric() || chars[i + 1] == '_') {
            let mut j = i + 1;
            while j < chars.len() && (chars[j].is_alphanumeric() || chars[j] == '_') {
                j += 1;
            }
            let name: String = chars[i + 1..j].iter().collect();
            out.push_str(&std::env::var(name).unwrap_or_default());
            i = j;
        } else {
            out.push(c);
            i += 1;
        }
    }
    out
}