package devices

import (
	"bufio"
	"bytes"
	"compress/gzip"
	_ "embed"
	"strings"
	"sync"
)

// device_names.tsv.gz maps lowercase hardware identifiers to retail names: Apple model
// identifiers ("iphone15,3" -> "iPhone 14 Pro Max") and Android model numbers from Google
// Play's supported devices list ("sm-s928b" -> "Galaxy S24 Ultra").
//
//go:embed device_names.tsv.gz
var deviceNamesGz []byte

var (
	namesOnce   sync.Once
	deviceNames map[string]string
)

func loadDeviceNames() {
	deviceNames = map[string]string{}
	zr, err := gzip.NewReader(bytes.NewReader(deviceNamesGz))
	if err != nil {
		return
	}
	defer zr.Close()
	sc := bufio.NewScanner(zr)
	for sc.Scan() {
		if key, name, ok := strings.Cut(sc.Text(), "\t"); ok {
			deviceNames[key] = name
		}
	}
}

// FriendlyModel turns what a phone reports ("iPhone15,3", "Samsung SM-S928B") into the name
// people know it by. Already readable names ("Pixel 9 Pro") and unknown models pass through.
func FriendlyModel(raw string) string {
	s := strings.TrimSpace(raw)
	if s == "" {
		return s
	}
	namesOnce.Do(loadDeviceNames)
	key := strings.ToLower(s)
	if name, ok := deviceNames[key]; ok {
		return name
	}
	// Android reports "<manufacturer> <model>".
	if _, model, ok := strings.Cut(key, " "); ok {
		if name, ok := deviceNames[strings.TrimSpace(model)]; ok {
			return name
		}
	}
	return s
}
