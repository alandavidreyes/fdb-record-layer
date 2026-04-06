# Relational gRPC sample (Go)

Go **1.25.3+** sample that uses **`database/sql`** against **fdb-relational-server** via gRPC. The custom driver (`fdbrelsql`) maps:

- `DB.Exec*` → `JDBCService.Update` (DDL / catalog updates, same as the Java tests)
- `DB.Query*` → `JDBCService.Execute` (returns a protobuf `ResultSet` as `sql.Rows`)

It also demonstrates a schema template with a **TTL index** (`CREATE TTL INDEX ... OPTIONS (TTL_SECONDS = ...)`).

## Prerequisites

- **Go 1.25.3+** (uses the `tool` directive and `go tool protoc-gen-go` / `go tool protoc-gen-go-grpc`)
- **`protoc`** ([install](https://grpc.io/docs/protoc-installation/)) when you need to regenerate stubs
- A running FoundationDB cluster and **fdb-relational-server** (default gRPC port **1111**)

## Toolchain (`go tool` + wrapper scripts)

Module tools are declared in `go.mod`:

```go
tool (
    google.golang.org/grpc/cmd/protoc-gen-go-grpc
    google.golang.org/protobuf/cmd/protoc-gen-go
)
```

Shell wrappers in [`tools/`](tools/) exist so `protoc` can find plugins on `PATH` (they run `go tool protoc-gen-go` and `go tool protoc-gen-go-grpc`). `make proto` prepends `tools/` to `PATH` and runs `chmod +x` on those scripts.

Sync tool versions after editing `go.mod`:

```bash
go mod tidy
```

## Regenerate protobuf / gRPC stubs

`make proto` reads the **canonical** descriptors from

`fdb-relational-grpc/src/main/proto/grpc/relational/jdbc/v1/`

(relative to the repo root: `../../fdb-relational-grpc/src/main/proto` from this directory). The Java tree does not set `option go_package`, so the Makefile passes **`protoc-gen-go` / `protoc-gen-go-grpc` `M` mappings** (e.g. `Mgrpc/relational/jdbc/v1/jdbc.proto=…/relationaljdbcpb/grpc/relational/jdbc/v1;jdbcv1`) to assign the Go import path and package name at compile time.

`google/protobuf/any.proto` is still vendored under `third_party/` so `protoc` does not need a system protobuf include path.

Generated Go lives in `relationaljdbcpb/` (avoids the repo-root `**/gen/*` gitignore). If you change the module path in `go.mod`, update the **`GO_PBPKG`** variable in the `Makefile` to match.

```bash
make proto
```

## `database/sql` driver (`fdbrelsql`)

Import the driver (side-effect registration) and open a DB with a **`fdbrel://`** URL:

```go
import _ "example.com/fdb-record-layer/samples/relational-grpc-go/fdbrelsql"

db, err := sql.Open("fdbrel", "fdbrel://localhost:1111?database=%2F__SYS&schema=CATALOG")
```

- **`database`** — relational database path (URL-encoded; default `/__SYS` if omitted)
- **`schema`** — schema name (default `CATALOG`)

Or use `fdbrelsql.NewConnector(dsn)` with `sql.OpenDB` for the same DSN string.

**Limitations (sample scope):** no SQL parameters (`?`), no transactions / `Begin`, plaintext gRPC only, and only common scalar column types in `Rows` (no nested struct/array cells).

## Run the relational server

From the **repository root**, with `FDB_CLUSTER_FILE` set (or a default cluster file available):

```bash
./gradlew :fdb-relational-server:run --args='-g 1111'
```

Use a matching address for the client (`-addr` or `RELATIONAL_GRPC_ADDR`).

## Run this client

```bash
cd samples/relational-grpc-go
go run ./cmd/client
```

The client creates the TTL template and database, then runs `select * from databases` through `QueryContext`.

## TTL note

`TTL_SECONDS` configures retention on the index; **expiration is not run automatically by the server**. Use Record Layer `TtlExpireOperation` / `TtlIndexMaintenance` (Java) for deletes.

## Module path

The module is `example.com/fdb-record-layer/samples/relational-grpc-go`. If you fork or publish, update `go.mod`, `option go_package` in the copied protos, imports, and the `Makefile` paths accordingly.
