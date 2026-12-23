# Kiln

A JSON-like config language made to be better **opinionatedly** by F&FDevs

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![PyPI](https://img.shields.io/badge/PyPI-kiln--lang-blue.svg)](https://pypi.org/project/kiln-lang/)
[![npm](https://img.shields.io/badge/npm-kiln--lang-red.svg)](https://www.npmjs.com/package/kiln-lang)
[![Go](https://img.shields.io/badge/Go-kiln-00ADD8.svg)](https://pkg.go.dev/github.com/F-FDevs/Kiln/Go)
[![Crates.io](https://img.shields.io/badge/crates.io-kiln-orange.svg)](https://crates.io/crates/kiln-lang)
[![Maven Central](https://img.shields.io/badge/Maven%20Central-1.0.0-blueviolet.svg)](https://central.sonatype.com/artifact/com.flowmination/kiln)

## Overview

A Kiln (.kl) file removes the need to enter both double-quotes and curly braces used by JSON. Further, Kiln introduces a new comment syntax of `>> ... <<`, and provides the ability to define and reference anchors (`&base` / `*base`) and to insert other files using `@include`. Environment variables can also be referenced using `$VAR`.

```kiln
>> app config <<
name    : myapp
port    : 8080
debug   : true

server {
  host : localhost
  port : 8080
}

tags : [web, api, cli]

defaults : &base {
  timeout : 30
  retries : 3
}

prod : *base

@include "secrets.kl"
```

## Implementations

| Language | Package | Install | From |
|---|---|---|---|
| Python | `kiln-lang` | `pip install kiln-lang` | [`py/`](./py) |
| TypeScript/JS | `kiln-lang` | `npm install kiln-lang` | [`ts/`](./ts) |
| Go | `kiln` | `go get github.com/F-FDevs/Kiln/Go` | [`Go/`](./Go) |
| Rust | `kiln` | `cargo add kiln-lang` | [`rust/`](./rust) |
| Java | `com.flowmination:kiln` | Maven Central (1.0.0) | [`Java/`](./Java) |

## Language

For complete details on the Kiln language (syntax, data, comments, anchors, includes, environment variables, validation, resolution order, and canonical formatting) see [`SKILL.md`](./SKILL.md).

## Examples

### Python

```python
from kiln import load_file

cfg = load_file("config.kl")
print(cfg["port"])          # 8080
print(cfg["server.host"])   # localhost
```

### TypeScript/JS

```typescript
import { loadFile } from "kiln-lang";

const cfg = loadFile("config.kl");
console.log(cfg.port);            // 8080
console.log(cfg.server.host);     // localhost
```

### Go

```go
package main

import (
    "fmt"
    kiln "github.com/F-FDevs/Kiln/Go"
)

func main() {
    v, err := kiln.LoadFile("config.kl", true, true)
    if err != nil {
        panic(err)
    }
    fmt.Println(v)
}
```

### Rust

```rust
fn main() {
    let doc = kiln::load_file("config.kl", true).unwrap();
    let v = doc.to_value();
    println!("{:?}", v);
}
```

### Java

```java
import kiln.Kiln;

public class Main {
    public static void main(String[] args) throws Exception {
        Object cfg = Kiln.loadFile("config.kl", true, true);
        System.out.println(cfg);
    }
}
```

## MIT License
```
Copyright © 2026 Lia Melo & Hazel Clove

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
``` 
