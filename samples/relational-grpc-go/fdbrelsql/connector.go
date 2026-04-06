package fdbrelsql

import (
	"context"
	"database/sql/driver"
	"sync"

	jdbcv1 "example.com/fdb-record-layer/samples/relational-grpc-go/relationaljdbcpb/grpc/relational/jdbc/v1"

	"google.golang.org/grpc"
)

type dialFunc func(addr string) (*grpc.ClientConn, error)

type connector struct {
	cfg  dsnConfig
	dial dialFunc

	mu  sync.Mutex
	cc  *grpc.ClientConn
	ref int
}

func newConnector(dsn string, dial dialFunc) (*connector, error) {
	cfg, err := parseDSN(dsn)
	if err != nil {
		return nil, err
	}
	if dial == nil {
		dial = insecureDial
	}
	return &connector{cfg: cfg, dial: dial}, nil
}

func (c *connector) Connect(ctx context.Context) (driver.Conn, error) {
	_ = ctx
	c.mu.Lock()
	if c.cc == nil {
		cc, err := c.dial(c.cfg.addr)
		if err != nil {
			c.mu.Unlock()
			return nil, err
		}
		c.cc = cc
	}
	c.ref++
	stub := jdbcv1.NewJDBCServiceClient(c.cc)
	cfg := c.cfg
	c.mu.Unlock()
	return &grpcConn{co: c, stub: stub, cfg: cfg}, nil
}

func (c *connector) Driver() driver.Driver {
	return fdbDriver{}
}

func (c *connector) release() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.ref--
	if c.ref > 0 {
		return nil
	}
	if c.cc != nil {
		err := c.cc.Close()
		c.cc = nil
		return err
	}
	return nil
}
