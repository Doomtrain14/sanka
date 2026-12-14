package groups

import "testing"

func TestNormalizeJoinCode(t *testing.T) {
	cases := []struct{ in, want string }{
		{"GRP-ABCD-2345", "GRP-ABCD-2345"},
		{"grpabcd2345", "GRP-ABCD-2345"},
		{"abcd2345", "GRP-ABCD-2345"},
		{" grp abcd 2345 ", "GRP-ABCD-2345"},
		{"Join my private Sanka group 'Family' using code: GRP-ABCD-2345", "GRP-ABCD-2345"},
		{"sanka://join/GRP-ABCD-2345", "GRP-ABCD-2345"},
	}
	for _, c := range cases {
		if got := NormalizeJoinCode(c.in); got != c.want {
			t.Errorf("NormalizeJoinCode(%q) = %q, want %q", c.in, got, c.want)
		}
	}
}