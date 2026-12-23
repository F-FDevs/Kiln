// rust/src/serialize.rs
use crate::ast::{Document, Entry, Node};

const INLINE_THRESHOLD: usize = 60;

pub fn serialize(doc: &Document) -> String {
    let mut out: Vec<String> = Vec::new();
    if let Some(c) = &doc.comment {
        out.push(format!(">> {} <<", c));
    }
    let body = emit_entries(&doc.entries, 0);
    if !body.is_empty() {
        out.push(body);
    }
    if out.is_empty() {
        String::new()
    } else {
        format!("{}\n", out.join("\n"))
    }
}

fn emit_entries(entries: &[Entry], indent: usize) -> String {
    let pad = "  ".repeat(indent);
    let key_len = entries.iter()
        .filter(|e| !e.key.is_empty())
        .map(|e| key_text(e).len())
        .max()
        .unwrap_or(0);
    let mut lines = Vec::new();
    for e in entries {
        lines.extend(emit_entry(e, indent, &pad, key_len));
    }
    lines.join("\n")
}

fn key_text(e: &Entry) -> String {
    if e.key_style == "bare" {
        e.key.clone()
    } else {
        format!("\"{}\"", e.key)
    }
}

fn emit_entry(e: &Entry, indent: usize, pad: &str, key_len: usize) -> Vec<String> {
    if let Some(Node::Include { path, .. }) = &e.value {
        let mut line = format!("{}@include \"{}\"", pad, path);
        if let Some(c) = &e.comment {
            line.push_str(&format!("  >> {} <<", c));
        }
        return vec![line];
    }

    let key = key_text(e);

    if let Some(Node::Anchor { name, value, .. }) = &e.value {
        if let Node::Object { entries, .. } = value.as_ref() {
            let mut out = Vec::new();
            if let Some(c) = &e.comment {
                out.push(format!("{}>> {} <<", pad, c));
            }
            out.push(format!("{}{} &{} {{", pad, key, name));
            let body = emit_entries(entries, indent + 1);
            if !body.is_empty() {
                out.push(body);
            }
            out.push(format!("{}}}", pad));
            return out;
        }
    }

    if let Some(Node::Object { entries, .. }) = &e.value {
        if !can_inline(e.value.as_ref().unwrap()) {
            let mut out = Vec::new();
            if let Some(c) = &e.comment {
                out.push(format!("{}>> {} <<", pad, c));
            }
            out.push(format!("{}{} {{", pad, key));
            let body = emit_entries(entries, indent + 1);
            if !body.is_empty() {
                out.push(body);
            }
            out.push(format!("{}}}", pad));
            return out;
        }
    }

    let val = emit_value(e.value.as_ref(), indent, false);
    let aligned = if key.len() < key_len {
        format!("{}{}", key, " ".repeat(key_len - key.len()))
    } else {
        key
    };
    let mut line = format!("{}{} : {}", pad, aligned, val);
    if let Some(c) = &e.comment {
        line.push_str(&format!("  >> {} <<", c));
    }
    vec![line]
}

fn can_inline(v: &Node) -> bool {
    emit_value(Some(v), 0, true).len() <= INLINE_THRESHOLD
}

fn emit_value(v: Option<&Node>, indent: usize, inline: bool) -> String {
    match v {
        None => "null".to_string(),
        Some(Node::String { value, style, .. }) => emit_string(value, style),
        Some(Node::Int { value, .. }) => value.to_string(),
        Some(Node::Float { value, .. }) => {
            let s = format!("{}", value);
            if s.contains('.') || s.contains('e') || s.contains('E') {
                s
            } else {
                format!("{}.0", s)
            }
        }
        Some(Node::Bool { value, .. }) => value.to_string(),
        Some(Node::Null { .. }) => "null".to_string(),
        Some(Node::Anchor { name, value, .. }) => {
            format!("&{} {}", name, emit_value(Some(value), indent, inline))
        }
        Some(Node::Ref { name, .. }) => format!("*{}", name),
        Some(Node::Include { path, .. }) => format!("@include \"{}\"", path),
        Some(Node::Array { items, .. }) => {
            if inline || can_inline(v.unwrap()) {
                let parts: Vec<String> = items.iter()
                    .map(|x| emit_value(Some(x), indent, true))
                    .collect();
                format!("[{}]", parts.join(", "))
            } else {
                let pad = "  ".repeat(indent + 1);
                let lines: Vec<String> = items.iter()
                    .map(|x| format!("{}{}", pad, emit_value(Some(x), indent + 1, false)))
                    .collect();
                format!("[\n{}\n{}]", lines.join("\n"), "  ".repeat(indent))
            }
        }
        Some(Node::Object { entries, .. }) => {
            if inline || can_inline(v.unwrap()) {
                let parts: Vec<String> = entries.iter()
                    .map(|e| format!("{}: {}", key_text(e), emit_value(e.value.as_ref(), indent, true)))
                    .collect();
                format!("{{{}}}", parts.join(", "))
            } else {
                let pad = "  ".repeat(indent + 1);
                let lines: Vec<String> = entries.iter()
                    .map(|e| format!("{}{}: {}", pad, key_text(e), emit_value(e.value.as_ref(), indent + 1, true)))
                    .collect();
                format!("{{\n{}\n{}}}", lines.join("\n"), "  ".repeat(indent))
            }
        }
    }
}

fn emit_string(value: &str, style: &str) -> String {
    if style == "bare" && is_bare_ok(value) {
        return value.to_string();
    }
    if style == "`" {
        return format!("`{}`", value);
    }
    if style == "\"\"\"" {
        return format!("\"\"\"{}\"\"\"", escape_str(value, "\""));
    }
    if style == "'" {
        return format!("'{}'", escape_str(value, "'"));
    }
    format!("\"{}\"", escape_str(value, "\""))
}

fn is_bare_ok(s: &str) -> bool {
    let mut chars = s.chars();
    match chars.next() {
        None => return false,
        Some(c) if c.is_ascii_alphabetic() || c == '_' => {}
        _ => return false,
    }
    s.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '.' || c == '-' || c == '/')
}

fn escape_str(s: &str, quote: &str) -> String {
    let mut out = String::new();
    for c in s.chars() {
        match c {
            '\n' => out.push_str("\\n"),
            '\t' => out.push_str("\\t"),
            '\r' => out.push_str("\\r"),
            '\u{0008}' => out.push_str("\\b"),
            '\u{000C}' => out.push_str("\\f"),
            '\\' => out.push_str("\\\\"),
            c if c.to_string() == quote => {
                out.push('\\');
                out.push(c);
            }
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{{{:X}}}", c as u32)),
            c => out.push(c),
        }
    }
    out
}