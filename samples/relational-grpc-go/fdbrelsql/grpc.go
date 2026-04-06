package fdbrelsql

import (
	"google.golang.org/grpc"
	"google.golang.org/grpc/credentials/insecure"
)

func insecureDial(addr string) (*grpc.ClientConn, error) {
	return grpc.NewClient(addr, grpc.WithTransportCredentials(insecure.NewCredentials()))
}
