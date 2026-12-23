// Go/resolve.go
package kiln

import (
	"os"
	"path/filepath"
	"strings"
)

func Resolve(doc *Document, baseDir string, env bool) (*Document, error) {
	doc, err := expandIncludes(doc, baseDir, map[string]bool{})
	if err != nil {
		return nil, err
	}
	anchors := map[string]Node{}
	if err := collectAnchors(doc.Entries, anchors); err != nil {
		return nil, err
	}
	if err := resolveAnchors(anchors); err != nil {
		return nil, err
	}
	doc, err = replaceRefsDoc(doc, anchors)
	if err != nil {
		return nil, err
	}
	if env {
		doc = expandEnvDoc(doc)
	}
	if err := checkDuplicates(doc.Entries, "document"); err != nil {
		return nil, err
	}
	return doc, nil
}

func expandIncludes(doc *Document, baseDir string, seen map[string]bool) (*Document, error) {
	var out []Entry
	for _, e := range doc.Entries {
		if inc, ok := e.Value.(*IncludeNode); ok {
			full := filepath.Join(baseDir, inc.Path)
			info, err := os.Stat(full)
			if err != nil || info.IsDir() {
				return nil, newError(e.Line, e.Col, "include not found: "+full)
			}
			real, err := filepath.Abs(full)
			if err != nil {
				return nil, newError(e.Line, e.Col, "include not found: "+full)
			}
			if seen[real] {
				return nil, newError(e.Line, e.Col, "include cycle detected: "+inc.Path)
			}
			data, err := os.ReadFile(full)
			if err != nil {
				return nil, newError(e.Line, e.Col, "include not found: "+full)
			}
			tokens, err := NewLexer(string(data)).Tokenize()
			if err != nil {
				return nil, err
			}
			sub, err := NewParser(tokens).ParseDocument()
			if err != nil {
				return nil, err
			}
			nextSeen := map[string]bool{}
			for k, v := range seen {
				nextSeen[k] = v
			}
			nextSeen[real] = true
			expanded, err := expandIncludes(sub, filepath.Dir(full), nextSeen)
			if err != nil {
				return nil, err
			}
			if e.Comment != "" && len(expanded.Entries) > 0 {
				first := &expanded.Entries[0]
				if first.Comment == "" {
					first.Comment = e.Comment
				} else {
					first.Comment = e.Comment + "\n" + first.Comment
				}
			} else if e.Comment != "" {
				if doc.Comment == "" {
					doc.Comment = e.Comment
				} else {
					doc.Comment = doc.Comment + "\n" + e.Comment
				}
			}
			out = append(out, expanded.Entries...)
		} else {
			if err := expandIncludesInValue(e.Value, baseDir, seen); err != nil {
				return nil, err
			}
			out = append(out, e)
		}
	}
	return &Document{Entries: out, Comment: doc.Comment}, nil
}

func expandIncludesInValue(v Node, baseDir string, seen map[string]bool) error {
	switch n := v.(type) {
	case *ObjectNode:
		sub := &Document{Entries: n.Entries}
		expanded, err := expandIncludes(sub, baseDir, seen)
		if err != nil {
			return err
		}
		n.Entries = expanded.Entries
	case *ArrayNode:
		for _, item := range n.Items {
			if err := expandIncludesInValue(item, baseDir, seen); err != nil {
				return err
			}
		}
	case *AnchorNode:
		if n.Value != nil {
			if err := expandIncludesInValue(n.Value, baseDir, seen); err != nil {
				return err
			}
		}
	}
	return nil
}

func collectAnchors(entries []Entry, anchors map[string]Node) error {
	for _, e := range entries {
		if err := collectAnchorsValue(e.Value, anchors); err != nil {
			return err
		}
	}
	return nil
}

func collectAnchorsValue(v Node, anchors map[string]Node) error {
	if v == nil {
		return nil
	}
	switch n := v.(type) {
	case *AnchorNode:
		if _, exists := anchors[n.Name]; exists {
			return newError(n.Line, n.Col, "duplicate anchor &"+n.Name)
		}
		anchors[n.Name] = n.Value
		return collectAnchorsValue(n.Value, anchors)
	case *ObjectNode:
		return collectAnchors(n.Entries, anchors)
	case *ArrayNode:
		for _, item := range n.Items {
			if err := collectAnchorsValue(item, anchors); err != nil {
				return err
			}
		}
	}
	return nil
}

func resolveAnchors(anchors map[string]Node) error {
	for pass := 0; pass <= len(anchors); pass++ {
		changed := false
		for name, val := range anchors {
			if hasRef(val) {
				anchors[name] = replaceRefs(val, anchors, 0, 0)
				changed = true
			}
		}
		if !changed {
			return nil
		}
	}
	return newError(0, 0, "anchor reference cycle")
}

func hasRef(v Node) bool {
	if v == nil {
		return false
	}
	switch n := v.(type) {
	case *RefNode:
		return true
	case *AnchorNode:
		return hasRef(n.Value)
	case *ObjectNode:
		for _, e := range n.Entries {
			if hasRef(e.Value) {
				return true
			}
		}
	case *ArrayNode:
		for _, item := range n.Items {
			if hasRef(item) {
				return true
			}
		}
	}
	return false
}

func replaceRefsDoc(doc *Document, anchors map[string]Node) (*Document, error) {
	for i := range doc.Entries {
		v, err := replaceRefsChecked(doc.Entries[i].Value, anchors, doc.Entries[i].Line, doc.Entries[i].Col)
		if err != nil {
			return nil, err
		}
		doc.Entries[i].Value = v
	}
	return doc, nil
}

func replaceRefs(v Node, anchors map[string]Node, line, col int) Node {
	out, _ := replaceRefsChecked(v, anchors, line, col)
	return out
}

func replaceRefsChecked(v Node, anchors map[string]Node, line, col int) (Node, error) {
	if v == nil {
		return nil, nil
	}
	switch n := v.(type) {
	case *RefNode:
		target, ok := anchors[n.Name]
		if !ok {
			return nil, newError(line, col, "undefined anchor *"+n.Name)
		}
		return deepCopy(target), nil
	case *AnchorNode:
		inner, err := replaceRefsChecked(n.Value, anchors, line, col)
		if err != nil {
			return nil, err
		}
		n.Value = inner
		return n, nil
	case *ObjectNode:
		for i := range n.Entries {
			inner, err := replaceRefsChecked(n.Entries[i].Value, anchors, n.Entries[i].Line, n.Entries[i].Col)
			if err != nil {
				return nil, err
			}
			n.Entries[i].Value = inner
		}
		return n, nil
	case *ArrayNode:
		for i, item := range n.Items {
			inner, err := replaceRefsChecked(item, anchors, line, col)
			if err != nil {
				return nil, err
			}
			n.Items[i] = inner
		}
		return n, nil
	}
	return v, nil
}

func deepCopy(n Node) Node {
	switch v := n.(type) {
	case *ObjectNode:
		entries := make([]Entry, len(v.Entries))
		for i, e := range v.Entries {
			entries[i] = Entry{
				Key: e.Key, KeyStyle: e.KeyStyle,
				Value: deepCopy(e.Value), Comment: e.Comment,
				Line: e.Line, Col: e.Col,
			}
		}
		return &ObjectNode{Entries: entries, Line: v.Line, Col: v.Col}
	case *ArrayNode:
		items := make([]Node, len(v.Items))
		for i, item := range v.Items {
			items[i] = deepCopy(item)
		}
		return &ArrayNode{Items: items, Line: v.Line, Col: v.Col}
	case *AnchorNode:
		return &AnchorNode{Name: v.Name, Value: deepCopy(v.Value), Line: v.Line, Col: v.Col}
	case *StringNode:
		return &StringNode{Value: v.Value, Style: v.Style, Line: v.Line, Col: v.Col}
	case *IntNode:
		return &IntNode{Value: v.Value, Line: v.Line, Col: v.Col}
	case *FloatNode:
		return &FloatNode{Value: v.Value, Line: v.Line, Col: v.Col}
	case *BoolNode:
		return &BoolNode{Value: v.Value, Line: v.Line, Col: v.Col}
	case *NullNode:
		return &NullNode{Line: v.Line, Col: v.Col}
	case *RefNode:
		return &RefNode{Name: v.Name, Line: v.Line, Col: v.Col}
	case *IncludeNode:
		return &IncludeNode{Path: v.Path, Line: v.Line, Col: v.Col}
	}
	return n
}

func checkDuplicates(entries []Entry, scope string) error {
	seen := map[string]bool{}
	for _, e := range entries {
		if e.Key == "" {
			continue
		}
		if seen[e.Key] {
			return newError(e.Line, e.Col, "duplicate key '"+e.Key+"' in "+scope)
		}
		seen[e.Key] = true
		switch v := e.Value.(type) {
		case *ObjectNode:
			if err := checkDuplicates(v.Entries, "block '"+e.Key+"'"); err != nil {
				return err
			}
		case *AnchorNode:
			if obj, ok := v.Value.(*ObjectNode); ok {
				if err := checkDuplicates(obj.Entries, "block '"+e.Key+"'"); err != nil {
					return err
				}
			}
		}
	}
	return nil
}

func expandEnvDoc(doc *Document) *Document {
	for i := range doc.Entries {
		doc.Entries[i].Value = expandEnv(doc.Entries[i].Value)
	}
	return doc
}

func expandEnv(v Node) Node {
	switch n := v.(type) {
	case *StringNode:
		if n.Style == "`" {
			return n
		}
		n.Value = expandEnvStr(n.Value)
		return n
	case *ObjectNode:
		for i := range n.Entries {
			n.Entries[i].Value = expandEnv(n.Entries[i].Value)
		}
		return n
	case *ArrayNode:
		for i := range n.Items {
			n.Items[i] = expandEnv(n.Items[i])
		}
		return n
	case *AnchorNode:
		n.Value = expandEnv(n.Value)
		return n
	}
	return v
}

func expandEnvStr(s string) string {
	var out strings.Builder
	runes := []rune(s)
	for i := 0; i < len(runes); i++ {
		c := runes[i]
		if c == '$' && i+1 < len(runes) && runes[i+1] == '$' {
			out.WriteRune('$')
			i++
		} else if c == '$' && i+1 < len(runes) && runes[i+1] == '{' {
			j := i + 2
			for j < len(runes) && runes[j] != '}' {
				j++
			}
			if j < len(runes) {
				out.WriteString(os.Getenv(string(runes[i+2 : j])))
				i = j
			} else {
				out.WriteRune(c)
			}
		} else if c == '$' && i+1 < len(runes) {
			j := i + 1
			for j < len(runes) && ((runes[j] >= 'A' && runes[j] <= 'Z') || (runes[j] >= 'a' && runes[j] <= 'z') || (runes[j] >= '0' && runes[j] <= '9') || runes[j] == '_') {
				j++
			}
			if j > i+1 {
				out.WriteString(os.Getenv(string(runes[i+1 : j])))
				i = j - 1
			} else {
				out.WriteRune(c)
			}
		} else {
			out.WriteRune(c)
		}
	}
	return out.String()
}