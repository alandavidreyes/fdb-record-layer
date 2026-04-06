package fdbrelsql

import (
	"fmt"
	"net/url"
	"strings"
)

type dsnConfig struct {
	addr     string
	database string
	schema   string
}

func parseDSN(raw string) (dsnConfig, error) {
	if !strings.Contains(raw, "://") {
		return dsnConfig{}, fmt.Errorf("fdbrelsql: DSN must be a URL with scheme fdbrel:// (got %q)", raw)
	}
	u, err := url.Parse(raw)
	if err != nil {
		return dsnConfig{}, fmt.Errorf("fdbrelsql: parse DSN: %w", err)
	}
	if u.Scheme != "fdbrel" {
		return dsnConfig{}, fmt.Errorf("fdbrelsql: scheme must be fdbrel (got %q)", u.Scheme)
	}
	if u.Host == "" {
		return dsnConfig{}, fmt.Errorf("fdbrelsql: missing host:port in DSN")
	}
	q := u.Query()
	db := q.Get("database")
	if db == "" {
		db = "/__SYS"
	}
	schema := q.Get("schema")
	if schema == "" {
		schema = "CATALOG"
	}
	return dsnConfig{
		addr:     u.Host,
		database: db,
		schema:   schema,
	}, nil
}
