# Generate Go gRPC stubs from fdb-relational-grpc protos (no copies). Go import path is set via
# protoc-gen-go M= mappings (equivalent to option go_package in each .proto).
FDB_PROTO := $(CURDIR)/../../fdb-relational-grpc/src/main/proto
WKT_ROOT := $(CURDIR)/third_party
TOOLS := $(CURDIR)/tools
export PATH := $(TOOLS):$(PATH)

# Full go_package value: module/path;jdbcv1
GO_PBPKG := example.com/fdb-record-layer/samples/relational-grpc-go/relationaljdbcpb/grpc/relational/jdbc/v1;jdbcv1

PROTO_FILES := \
	$(FDB_PROTO)/grpc/relational/jdbc/v1/column.proto \
	$(FDB_PROTO)/grpc/relational/jdbc/v1/continuation.proto \
	$(FDB_PROTO)/grpc/relational/jdbc/v1/result_set.proto \
	$(FDB_PROTO)/grpc/relational/jdbc/v1/jdbc.proto

GO_M_OPTS := \
	"--go_opt=Mgrpc/relational/jdbc/v1/column.proto=$(GO_PBPKG)" \
	"--go_opt=Mgrpc/relational/jdbc/v1/continuation.proto=$(GO_PBPKG)" \
	"--go_opt=Mgrpc/relational/jdbc/v1/result_set.proto=$(GO_PBPKG)" \
	"--go_opt=Mgrpc/relational/jdbc/v1/jdbc.proto=$(GO_PBPKG)"

GRPC_M_OPTS := \
	"--go-grpc_opt=Mgrpc/relational/jdbc/v1/column.proto=$(GO_PBPKG)" \
	"--go-grpc_opt=Mgrpc/relational/jdbc/v1/continuation.proto=$(GO_PBPKG)" \
	"--go-grpc_opt=Mgrpc/relational/jdbc/v1/result_set.proto=$(GO_PBPKG)" \
	"--go-grpc_opt=Mgrpc/relational/jdbc/v1/jdbc.proto=$(GO_PBPKG)"

.PHONY: proto run

proto:
	@command -v protoc >/dev/null 2>&1 || { echo "Install protoc: https://grpc.io/docs/protoc-installation/"; exit 1; }
	@test -d "$(FDB_PROTO)/grpc/relational/jdbc/v1" || { echo "Missing $(FDB_PROTO); run from repo clone with fdb-relational-grpc."; exit 1; }
	@chmod +x "$(TOOLS)/protoc-gen-go" "$(TOOLS)/protoc-gen-go-grpc"
	mkdir -p relationaljdbcpb/grpc/relational/jdbc/v1
	protoc \
		-I "$(FDB_PROTO)" \
		-I "$(WKT_ROOT)" \
		--go_out=relationaljdbcpb --go_opt=paths=source_relative \
		$(GO_M_OPTS) \
		--go-grpc_out=relationaljdbcpb --go-grpc_opt=paths=source_relative \
		$(GRPC_M_OPTS) \
		$(PROTO_FILES)

run: proto
	go run ./cmd/client
