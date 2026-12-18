//go:build !linux

package go_services

func lockClientUpdate(string) (func(), error) {
	return func() {}, nil
}
