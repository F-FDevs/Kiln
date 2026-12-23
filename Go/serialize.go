// Go/serialize.go
package kiln

import (
	"fmt"
	"strconv"
	"strings"
)

const inlineThreshold = 60

func Serialize(doc *Document) string {
	var out []string
	if doc.Comment != "" {
		out = append(out, ">> "+doc.Comment+" <<")
	}
	body := emitEntries(doc.Entries, 0)
	if body != "" {
		out = append(out, body)
	}
	if len(out) == 0 {
		return ""
	}
	return strings.Join(out, "\n") + "\n"
}

func emitEntries(entries []Entry, indent int) string {
	var lines []string
	pad := strings.Repeat("  ", indent)
	maxKey := 0
	for _, e := range entries {
		if e.Key != "" {
			if n := len(keyText(e)); n > maxKey {
				maxKey = n
			}
		}
	}
	for _, e := range entries {
		lines = append(lines, emitEntry(e, indent, pad, maxKey)...)
	}
	return strings.Join(lines, "\n")
}

func keyText(e Entry) string {
	if e.KeyStyle == "bare" {
		return e.Key
	}
	return `"` + e.Key + `"`
}

func emitEntry(e Entry, indent int, pad string, keyLen int) []string {
	if inc, ok := e.Value.(*IncludeNode); ok {
		line := pad + `@include "` + inc.Path + `"`
		if e.Comment != "" {
			line += "  >> " + e.Comment + " <<"
		}
		return []string{line}
	}

	key := keyText(e)

	if anchor, ok := e.Value.(*AnchorNode); ok {
		if obj, ok := anchor.Value.(*ObjectNode); ok {
			var out []string
			if e.Comment != "" {
				out = append(out, pad+">> "+e.Comment+" <<")
			}
			out = append(out, pad+key+" &"+anchor.Name+" {")
			if body := emitEntries(obj.Entries, indent+1); body != "" {
				out = append(out, body)
			}
			out = append(out, pad+"}")
			return out
		}
	}

	if obj, ok := e.Value.(*ObjectNode); ok && !canInline(obj) {
		var out []string
		if e.Comment != "" {
			out = append(out, pad+">> "+e.Comment+" <<")
		}
		out = append(out, pad+key+" {")
		if body := emitEntries(obj.Entries, indent+1); body != "" {
			out = append(out, body)
		}
		out = append(out, pad+"}")
		return out
	}

	val := emitValue(e.Value, indent, false)
	aligned := key
	if len(key) < keyLen {
		aligned = key + strings.Repeat(" ", keyLen-len(key))
	}
	line := pad + aligned + " : " + val
	if e.Comment != "" {
		line += "  >> " + e.Comment + " <<"
	}
	return []string{line}
}

func canInline(v Node) bool {
	return len(emitValue(v, 0, true)) <= inlineThreshold
}

func emitValue(v Node, indent int, inline bool) string {
	if v == nil {
		return "null"
	}
	switch n := v.(type) {
	case *StringNode:
		return emitString(n)
	case *IntNode:
		return strconv.FormatInt(n.Value, 10)
	case *FloatNode:
		s := strconv.FormatFloat(n.Value, 'g', -1, 64)
		if !strings.ContainsAny(s, ".eE") {
			s += ".0"
		}
		return s
	case *BoolNode:
		if n.Value {
			return "true"
		}
		return "false"
	case *NullNode:
		return "null"
	case *AnchorNode:
		return "&" + n.Name + " " + emitValue(n.Value, indent, inline)
	case *RefNode:
		return "*" + n.Name
	case *IncludeNode:
		return `@include "` + n.Path + `"`
	case *ArrayNode:
		if inline || canInline(n) {
			parts := make([]string, len(n.Items))
			for i, item := range n.Items {
				parts[i] = emitValue(item, indent, true)
			}
			return "[" + strings.Join(parts, ", ") + "]"
		}
		pad := strings.Repeat("  ", indent+1)
		lines := make([]string, len(n.Items))
		for i, item := range n.Items {
			lines[i] = pad + emitValue(item, indent+1, false)
		}
		return "[\n" + strings.Join(lines, "\n") + "\n" + strings.Repeat("  ", indent) + "]"
	case *ObjectNode:
		if inline || canInline(n) {
			parts := make([]string, len(n.Entries))
			for i, e := range n.Entries {
				parts[i] = keyText(e) + ": " + emitValue(e.Value, indent, true)
			}
			return "{" + strings.Join(parts, ", ") + "}"
		}
		pad := strings.Repeat("  ", indent+1)
		lines := make([]string, len(n.Entries))
		for i, e := range n.Entries {
			lines[i] = pad + keyText(e) + ": " + emitValue(e.Value, indent+1, true)
		}
		return "{\n" + strings.Join(lines, "\n") + "\n" + strings.Repeat("  ", indent) + "}"
	}
	return "null"
}

func emitString(s *StringNode) string {
	if s.Style == "bare" && isBareOK(s.Value) {
		return s.Value
	}
	if s.Style == "`" {
		return "`" + s.Value + "`"
	}
	if s.Style == `"""` {
		return `"""` + escapeStr(s.Value, `"`) + `"""`
	}
	if s.Style == "'" {
		return "'" + escapeStr(s.Value, `'`) + "'"
	}
	return `"` + escapeStr(s.Value, `"`) + `"`
}

func isBareOK(s string) bool {
	if s == "" {
		return false
	}
	c0 := s[0]
	if !((c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || c0 == '_') {
		return false
	}
	for _, c := range s {
		if !((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-' || c == '/') {
			return false
		}
	}
	return true
}

func escapeStr(s, quote string) string {
	var out strings.Builder
	for _, c := range s {
		switch c {
		case '\n':
			out.WriteString(`\n`)
		case '\t':
			out.WriteString(`\t`)
		case '\r':
			out.WriteString(`\r`)
		case '\b':
			out.WriteString(`\b`)
		case '\f':
			out.WriteString(`\f`)
		case '\\':
			out.WriteString(`\\`)
		default:
			if string(c) == quote {
				out.WriteString(`\` + quote)
			} else if c < 0x20 {
				out.WriteString(fmt.Sprintf(`\u{%X}`, c))
			} else {
				out.WriteRune(c)
			}
		}
	}
	return out.String()
}