---
name: kiln
description: Write, parse, validate, and serialize Kiln (.kl) configuration files.
---

# Kiln (Yet Another Settings Language)

Kiln is a configuration language similar to JSON, designed to be faster to type and easier to read. It is **not** JSON, TOML, or YAML.

## Core Rules

1. **Root is implicit**: Never wrap the whole file in `{ ... }`.
2. **Separators**: Newlines separate entries. Commas `,` are optional.
3. **Keys**: Bare words by default (`name`). Quote only if spaces/special chars.
4. **Strings**: Bare words by default. Quote only when needed.
5. **Blocks**: `section { ... }` without a colon.
6. **Anchored blocks**: `section &name { ... }` defines an anchor in place.
7. **Empty values**: `key :` parses as `null`. Bare `key` with no `:` and no `{` is an **error**.
8. **Duplicate keys**: Error, within any object/document, including across `@include`.
9. **Comments**: `>> ... <<` only. No `#`, `//`, or `/* */`.
10. **Env vars**: `$VAR` or `${VAR}`. `$$` escapes `$`. Undefined -> `""`. Raw strings not expanded.
11. **Anchors**: `&name value` defines, `*name` reuses (deep copy, no merge). Duplicate anchors / undefined refs are errors.
12. **Includes**: `@include "file.kl"`, relative to including file. Splice at position. Cycles / missing files are errors.

## Grammar

```ebnf
document   := entry*
entry      := key ':' value
            | key ':'                      (* empty value -> null *)
            | key block
            | '@include' string
block      := anchor? '{' entry* '}'
key        := bare_word | string
value      := object | array | string | number | bool | null
            | bare_word | anchor | ref | include
object     := '{' (entry (sep entry)*)? '}'
array      := '[' (value (sep value)*)? ']'
sep        := newline | ','
bare_word  := [A-Za-z_$][A-Za-z0-9_.\-/$]*
string     := '"' ... '"' | "'" ... "'" | '"""' ... '"""' | '`' ... '`'
number     := [+-]? ( '0x' hex | '0b' bin | dec ) ( '_' digits )*
bool       := 'true' | 'false'
null       := 'null'
anchor     := '&' name
ref        := '*' name
include    := '@include' string
comment    := '>>' ... '<<'
```

- `key :` followed by NEWLINE/EOF/`}`/`]`/`,` yields `null`.
- Bare `key` with no `:` and no `{` is a parse error.
- Comments attach to the next entry (or root if before first entry); an inline comment attaches to the entry on the same line.
- `${...}` inside bare words is consumed as part of the bare word; `_` in numbers is a digit separator stripped before parsing.

## Values

- **Bool**: `true`, `false`
- **Null**: `null`, or empty after `:` (`key :`)
- **Numbers**: decimal, float, exponent (`1e10`), hex (`0xFF`), binary (`0b1010`), underscores (`1_000_000`), `+`/`-`. `NaN` / `Infinity` are bare strings. 64-bit signed in Go/Rust/Java; arbitrary precision in Python; `BigInt` in TS.
- **Strings**:
  - Bare: `myapp`, `localhost`, `/etc/cert.pem`
  - Quoted: `"hello world"`, `'hello world'`
  - Multi-line: `"""line one\nline two"""`
  - Raw: `` `C:\Users\name\no_escapes` `` (no escapes, no env expansion)
  - Escapes: `\n`, `\t`, `\r`, `\b`, `\f`, `\"`, `\'`, `\\`, `\uXXXX`, `\u{XXXXXX}`
- **Arrays**: `[web, api, cli]` or multi-line with newline separators.
- **Objects**: `database { host : localhost }` or inline `point : {x: 1, y: 2}`.

## Comments

```kiln
>> full line comment <<
name    : myapp
port    : 8080   >> inline comment <<

>> multi
   line
   comment <<
```

## Anchors and References

```kiln
defaults : &base {
  timeout : 30
  retries : 3
}

prod : *base
```

`*base` substitutes a deep copy of the anchored value. Anchors are collected document-wide before refs are resolved (including inside arrays, nested objects, and chains like `a : &x *y`). Duplicate anchor names and undefined `*ref` are errors. No merge/override syntax.

## Includes

```kiln
@include "secrets.kl"
@include "database.kl"
```

Paths resolve relative to the **including** file. Included entries are spliced at the `@include` position. Circular includes are an error (keyed on resolved file path). Duplicate keys after splicing are an error. A comment on the `@include` line attaches to the first spliced entry.

## Environment Variables

```kiln
pass : $DB_PASSWORD
key  : ${STRIPE_KEY}
lit  : $$not_a_var
raw  : `$NOT_EXPANDED`
```

`$VAR` and `${VAR}` expand from the process environment; undefined expands to `""`. `$$` -> literal `$`. Raw strings (`` `...` ``) are never expanded; single and triple-quoted strings **are** expanded. Env does not apply to keys.

## Validation

Errors must report 1-based line and column: `line N, col M: message`.

- **Syntax errors**: unterminated string/raw/triple/comment; missing `}` or `]`; unexpected character/token/EOF; bare key without `:`/`{`; unknown `@directive`; `@include` without quoted path; anchored block without `{`; unknown/invalid escape or `\u`; malformed/overflow number; unterminated `${...}`.
- **Semantic errors**: duplicate key (object, document, or post-include); duplicate anchor; undefined `*ref`; anchor cycle; include not found; include cycle.
- **Not errors**: undefined env var (`""`); `NaN`/`Infinity` (strings); multiple comments before an entry (joined with `\n`).

## Resolution Order

Fixed pipeline:
1. **Parse** -> AST; duplicate-key check per object/document.
2. **Expand includes** — file-relative, cycle on resolved file path, splice at `@include`.
3. **Collect anchors** — recurse objects and arrays; duplicate anchor -> error.
4. **Resolve anchors** — refs inside anchor values to a fixpoint (handles chains); cycle -> error.
5. **Replace refs** — `*name` -> deep copy; undefined -> error.
6. **Expand env** (if enabled) — non-raw strings only.
7. **Duplicate-key check** again post-splice.

## Canonical Formatting

1. Align `:` per block to longest key + 1 space.
2. 2-space indent.
3. Expand non-inline objects into blocks:
   ```kiln
   defaults &base {
     timeout : 30
   }
   ```
4. Inline arrays/objects if rendered length <= 60 chars, else multi-line. Non-inline object inside array emits multi-line (not `{}`).
5. No trailing commas.
6. `\n` line endings only.
7. Preserve root and inline comments.
8. Remove quotes only if string is a valid bare word (`[A-Za-z_][A-Za-z0-9_.\-/$]*`).
9. Floats always include a decimal point (`1.0`, not `1`).
10. Escape `\n`, `\t`, `\r`, `\b`, `\f`, `\\`, matching quote, and control chars as `\u{XX}`.

## Full Example

```kiln
>> app config <<
name    : myapp
port    : 8080
debug   : true

database {
  host  : localhost
  user  : admin
  pass  : $DB_PASS

  tls {
    cert : /etc/cert.pem
    key  : /etc/key.pem
  }
}

tags : [web, api, cli]

defaults : &base {
  timeout : 30
  retries : 3
}

prod : *base

@include "secrets.kl"
```

## Common Mistakes

-  Root `{ "name": "myapp" }`
-  `#` or `//` comments
-  `database: { ... }` colon before block in canonical style
-  Bare `key` with no `:` or `{`
-  Duplicate keys (including across `@include`)
-  Unnecessary quotes
-  JSON syntax comments