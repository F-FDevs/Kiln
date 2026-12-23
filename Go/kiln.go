// Go/kiln.go
package kiln

import (
	"os"
	"path/filepath"
)

func Loads(src string, baseDir string, asMap bool, env bool) (interface{}, error) {
	tokens, err := NewLexer(src).Tokenize()
	if err != nil {
		return nil, err
	}
	doc, err := NewParser(tokens).ParseDocument()
	if err != nil {
		return nil, err
	}
	doc, err = Resolve(doc, baseDir, env)
	if err != nil {
		return nil, err
	}
	if asMap {
		return ToMap(doc), nil
	}
	return doc, nil
}

func Dumps(doc *Document) string {
	return Serialize(doc)
}

func LoadFile(path string, asMap bool, env bool) (interface{}, error) {
	if path == "" {
		path = "config.kl"
	} else if info, err := os.Stat(path); err == nil && info.IsDir() {
		path = filepath.Join(path, "config.kl")
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	baseDir := filepath.Dir(path)
	return Loads(string(data), baseDir, asMap, env)
}

func DumpFile(doc *Document, path string) error {
	return os.WriteFile(path, []byte(Dumps(doc)), 0644)
}

func ToMap(node interface{}) interface{} {
	switch n := node.(type) {
	case *Document:
		m := make(map[string]interface{})
		for _, e := range n.Entries {
			if e.Key != "" {
				m[e.Key] = ToMap(e.Value)
			}
		}
		return m
	case *ObjectNode:
		m := make(map[string]interface{})
		for _, e := range n.Entries {
			m[e.Key] = ToMap(e.Value)
		}
		return m
	case *ArrayNode:
		arr := make([]interface{}, len(n.Items))
		for i, item := range n.Items {
			arr[i] = ToMap(item)
		}
		return arr
	case *StringNode:
		return n.Value
	case *IntNode:
		return n.Value
	case *FloatNode:
		return n.Value
	case *BoolNode:
		return n.Value
	case *NullNode:
		return nil
	case *AnchorNode:
		return ToMap(n.Value)
	case *RefNode:
		return nil
	}
	return nil
}