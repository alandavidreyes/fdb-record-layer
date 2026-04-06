// Package fdbrelsql registers a database/sql driver named "fdbrel" that talks to
// fdb-relational-server over gRPC (JDBCService Update for Exec, Execute for Query).
//
// DSN form:
//
//	fdbrel://host:port?database=/__SYS&schema=CATALOG
//
// Query parameters database and schema default to /__SYS and CATALOG.
// The database path must be URL-encoded (e.g. %2F__SYS).
package fdbrelsql

import (
	"context"
	"database/sql"
	"database/sql/driver"
)

func init() {
	sql.Register("fdbrel", fdbDriver{})
}

type fdbDriver struct{}

func (fdbDriver) Open(name string) (driver.Conn, error) {
	c, err := newConnector(name, insecureDial)
	if err != nil {
		return nil, err
	}
	return c.Connect(context.Background())
}

func (fdbDriver) OpenConnector(name string) (driver.Connector, error) {
	return newConnector(name, insecureDial)
}

// NewConnector parses dsn and returns a driver.Connector (e.g. for sql.OpenDB).
// dsn uses the same form as sql.Open("fdbrel", dsn).
func NewConnector(dsn string) (driver.Connector, error) {
	return newConnector(dsn, insecureDial)
}
