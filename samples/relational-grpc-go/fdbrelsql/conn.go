package fdbrelsql

import (
	"context"
	"database/sql/driver"
	"errors"
	"fmt"
	"sync"

	jdbcv1 "example.com/fdb-record-layer/samples/relational-grpc-go/relationaljdbcpb/grpc/relational/jdbc/v1"

	"google.golang.org/grpc/status"
)

type grpcConn struct {
	co   *connector
	stub jdbcv1.JDBCServiceClient
	cfg  dsnConfig

	mu     sync.Mutex
	closed bool
}

func (c *grpcConn) Exec(query string, args []driver.Value) (driver.Result, error) {
	return c.ExecContext(context.Background(), query, valuesToNamed(args))
}

func (c *grpcConn) ExecContext(ctx context.Context, query string, args []driver.NamedValue) (driver.Result, error) {
	if err := c.checkOpen(); err != nil {
		return nil, err
	}
	if len(args) > 0 {
		return nil, fmt.Errorf("fdbrelsql: Exec parameters are not implemented")
	}
	resp, err := c.stub.Update(ctx, &jdbcv1.StatementRequest{
		Sql:      &query,
		Database: &c.cfg.database,
		Schema:   &c.cfg.schema,
	})
	if err != nil {
		return nil, grpcError(err)
	}
	return execResult{rows: int64(resp.GetRowCount())}, nil
}

func (c *grpcConn) Query(query string, args []driver.Value) (driver.Rows, error) {
	return c.QueryContext(context.Background(), query, valuesToNamed(args))
}

func (c *grpcConn) QueryContext(ctx context.Context, query string, args []driver.NamedValue) (driver.Rows, error) {
	if err := c.checkOpen(); err != nil {
		return nil, err
	}
	if len(args) > 0 {
		return nil, fmt.Errorf("fdbrelsql: Query parameters are not implemented")
	}
	resp, err := c.stub.Execute(ctx, &jdbcv1.StatementRequest{
		Sql:      &query,
		Database: &c.cfg.database,
		Schema:   &c.cfg.schema,
	})
	if err != nil {
		return nil, grpcError(err)
	}
	if resp.GetResultSet() == nil {
		return emptyRows{}, nil
	}
	return newRowsFromResultSet(resp.GetResultSet())
}

func (c *grpcConn) Prepare(query string) (driver.Stmt, error) {
	return c.PrepareContext(context.Background(), query)
}

func (c *grpcConn) PrepareContext(ctx context.Context, query string) (driver.Stmt, error) {
	if err := c.checkOpen(); err != nil {
		return nil, err
	}
	_ = ctx
	return &stmt{c: c, query: query}, nil
}

func (c *grpcConn) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return nil
	}
	c.closed = true
	return c.co.release()
}

func (c *grpcConn) Begin() (driver.Tx, error) {
	return nil, errors.New("fdbrelsql: transactions are not implemented (server auto-commit only)")
}

func (c *grpcConn) checkOpen() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return driver.ErrBadConn
	}
	return nil
}

func grpcError(err error) error {
	if s, ok := status.FromError(err); ok {
		return fmt.Errorf("fdbrelsql: %s", s.Message())
	}
	return fmt.Errorf("fdbrelsql: %w", err)
}

type execResult struct {
	rows int64
}

func (execResult) LastInsertId() (int64, error) { return 0, driver.ErrSkip }

func (r execResult) RowsAffected() (int64, error) { return r.rows, nil }
