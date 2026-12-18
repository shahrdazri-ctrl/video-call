package memory

import (
	"testing"

	"github.com/aether/backend/internal/store/storetest"
)

func TestAccounts(t *testing.T) { storetest.Accounts(t, New()) }

func TestKeys(t *testing.T) {
	s := New()
	storetest.Keys(t, s, s)
}

func TestMailbox(t *testing.T) {
	s := New()
	storetest.Mailbox(t, s, s)
}

func TestMedia(t *testing.T) {
	s := New()
	storetest.Media(t, s, s)
}

func TestPushEndpoints(t *testing.T)   { storetest.PushEndpoints(t, New()) }
func TestAccountSecurity(t *testing.T) { storetest.AccountSecurity(t, New()) }

func TestDirectory(t *testing.T) {
	s := New()
	storetest.Directory(t, s, s)
}

func TestAccountDeletion(t *testing.T) { storetest.AccountDeletion(t, New()) }
