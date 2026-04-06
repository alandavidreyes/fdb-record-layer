package fdbrelsql

import (
	"database/sql/driver"
	"fmt"
	"io"

	jdbcv1 "example.com/fdb-record-layer/samples/relational-grpc-go/relationaljdbcpb/grpc/relational/jdbc/v1"
)

type rowSet struct {
	cols []string
	rows [][]driver.Value
	i    int
}

func newRowsFromResultSet(rs *jdbcv1.ResultSet) (driver.Rows, error) {
	if rs == nil {
		return emptyRows{}, nil
	}
	cols := columnNames(rs.GetMetadata())
	protoRows := rs.GetRow()
	data := make([][]driver.Value, 0, len(protoRows))
	for _, pr := range protoRows {
		vals, err := structToValues(pr)
		if err != nil {
			return nil, err
		}
		data = append(data, vals)
	}
	return &rowSet{cols: cols, rows: data}, nil
}

func columnNames(meta *jdbcv1.ResultSetMetadata) []string {
	if meta == nil || meta.GetColumnMetadata() == nil {
		return nil
	}
	list := meta.GetColumnMetadata().GetColumnMetadata()
	names := make([]string, len(list))
	for i, cm := range list {
		if cm.GetName() != "" {
			names[i] = cm.GetName()
		} else {
			names[i] = cm.GetLabel()
		}
	}
	return names
}

func structToValues(st *jdbcv1.Struct) ([]driver.Value, error) {
	if st == nil || st.GetColumns() == nil {
		return nil, nil
	}
	cols := st.GetColumns().GetColumn()
	row := make([]driver.Value, len(cols))
	for i, col := range cols {
		v, err := protoColumnToValue(col)
		if err != nil {
			return nil, err
		}
		row[i] = v
	}
	return row, nil
}

func protoColumnToValue(c *jdbcv1.Column) (driver.Value, error) {
	if c == nil {
		return nil, nil
	}
	switch k := c.GetKind().(type) {
	case *jdbcv1.Column_Null, *jdbcv1.Column_NullType:
		return nil, nil
	case *jdbcv1.Column_String_:
		return k.String_, nil
	case *jdbcv1.Column_Long:
		return k.Long, nil
	case *jdbcv1.Column_Integer:
		return int64(k.Integer), nil
	case *jdbcv1.Column_Boolean:
		return k.Boolean, nil
	case *jdbcv1.Column_Double:
		return k.Double, nil
	case *jdbcv1.Column_Float:
		return float64(k.Float), nil
	case *jdbcv1.Column_Binary:
		return k.Binary, nil
	case *jdbcv1.Column_Uuid:
		if k.Uuid == nil {
			return nil, nil
		}
		return uuidString(k.Uuid), nil
	case *jdbcv1.Column_Struct, *jdbcv1.Column_Array:
		return nil, fmt.Errorf("fdbrelsql: struct/array column values are not supported in database/sql rows")
	default:
		return nil, fmt.Errorf("fdbrelsql: unsupported column kind %T", k)
	}
}

func uuidString(u *jdbcv1.Uuid) string {
	hi := uint64(u.GetMostSignificantBits())
	lo := uint64(u.GetLeastSignificantBits())
	return fmt.Sprintf("%08x-%04x-%04x-%04x-%012x",
		uint32(hi>>32),
		uint16((hi>>16)&0xffff),
		uint16(hi&0xffff),
		uint16(lo>>48),
		lo&0xffffffffffff)
}

func (r *rowSet) Columns() []string {
	return r.cols
}

func (r *rowSet) Close() error {
	return nil
}

func (r *rowSet) Next(dest []driver.Value) error {
	if r.i >= len(r.rows) {
		return io.EOF
	}
	src := r.rows[r.i]
	if len(dest) < len(src) {
		return fmt.Errorf("fdbrelsql: destination has %d slots, row has %d columns", len(dest), len(src))
	}
	copy(dest, src)
	r.i++
	return nil
}

type emptyRows struct{}

func (emptyRows) Columns() []string        { return nil }
func (emptyRows) Close() error             { return nil }
func (emptyRows) Next([]driver.Value) error { return io.EOF }
