package devices

import "testing"

func TestFriendlyModel(t *testing.T) {
	cases := map[string]string{
		"iPhone15,3":         "iPhone 14 Pro Max",
		"iPhone18,4":         "iPhone Air",
		"Samsung SM-S928B":   "Galaxy S24 Ultra",
		"SM-S928B":           "Galaxy S24 Ultra",
		"Xiaomi 2312DRAABG":  "Redmi Note 13 5G",
		"Google Pixel 9 Pro": "Google Pixel 9 Pro",
		"":                   "",
		"Mystery X1":         "Mystery X1",
	}
	for in, want := range cases {
		if got := FriendlyModel(in); got != want {
			t.Errorf("FriendlyModel(%q) = %q, want %q", in, got, want)
		}
	}
}
