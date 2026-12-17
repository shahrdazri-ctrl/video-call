# Retrains chat_v1.zdict (deterministic) and refreshes every bundled copy plus the benchmark fixtures.
DICTS = ../../core/network/src/main/assets/zdict/chat_v1.zdict,../../backend/internal/codec/chat_v1.zdict
FIXTURES = ../../core/network/src/test/resources/zdict/chat_bursts_v1.bin,../../backend/internal/codec/testdata/chat_bursts_v1.bin

.PHONY: all check test
all:
	go run . -out $(DICTS) -fixture $(FIXTURES)

check:
	go run . -check $(DICTS)

test:
	go vet ./...
	go test -count=1 ./...
