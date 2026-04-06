// Client example: database/sql over gRPC to create a schema template with a TTL index.
package main

import (
	"context"
	"database/sql"
	"flag"
	"fmt"
	"log"
	"net/url"
	"os"
	"time"

	_ "example.com/fdb-record-layer/samples/relational-grpc-go/fdbrelsql"
)

func main() {
	addr := flag.String("addr", envOr("RELATIONAL_GRPC_ADDR", "localhost:1111"), "gRPC host:port (relational server default 1111)")
	dbPath := flag.String("database", "/FRL/go_ttl_sample_db", "database path to create for the demo")
	template := flag.String("template", "go_ttl_sample_template", "schema template name")
	flag.Parse()

	dsn := fmt.Sprintf("fdbrel://%s?database=%s&schema=CATALOG",
		*addr, url.QueryEscape("/__SYS"))

	db, err := sql.Open("fdbrel", dsn)
	if err != nil {
		log.Fatalf("sql open: %v", err)
	}
	defer db.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()

	mustExec := func(sql string) {
		_, err := db.ExecContext(ctx, sql)
		if err != nil {
			log.Fatalf("exec %q: %v", sql, err)
		}
	}

	mustExec(fmt.Sprintf(`Drop database if exists "%s"`, *dbPath))
	mustExec(fmt.Sprintf("Drop schema template if exists %s", *template))

	createTemplate := fmt.Sprintf(
		`CREATE SCHEMA TEMPLATE %s `+
			`CREATE TABLE events (id bigint, created_at bigint, PRIMARY KEY(id)) `+
			`CREATE TTL INDEX idx_events_ttl ON events(created_at) OPTIONS (TTL_SECONDS = 86400)`,
		*template,
	)
	mustExec(createTemplate)

	mustExec(fmt.Sprintf(`create database "%s"`, *dbPath))
	mustExec(fmt.Sprintf(`create schema "%s/sample_schema" with template %s`, *dbPath, *template))

	rows, err := db.QueryContext(ctx, "select * from databases")
	if err != nil {
		log.Fatalf("query databases: %v", err)
	}
	defer rows.Close()
	n := 0
	for rows.Next() {
		n++
	}
	if err := rows.Err(); err != nil {
		log.Fatalf("rows: %v", err)
	}

	log.Printf("OK: created database %q with template %q (events + TTL index); saw %d row(s) from select * from databases.",
		*dbPath, *template, n)
	log.Printf("Note: TTL_SECONDS configures retention; expiry uses TtlExpireOperation / TtlIndexMaintenance in Java, not the server.")
}

func envOr(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}
