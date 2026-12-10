// Dashie's go2rtc fork entry point (HC 2026-10-15; decision 5: our own trimmed build, c-shared, hosted in a Service with
// android:process=":go2rtc"). Overlaid onto upstream go2rtc at the pinned tag by scripts/build-go2rtc.sh; it lives in
// the go2rtc module so it may import internal/....
//
// Trimmed to the relay's media path: RTSP source -> WebRTC, API on loopback. NOT included: exec/ffmpeg (U 10-15: they
// RUN PROGRAMS), homekit/hass/onvif/ngrok/webtorrent and the rest. Start runs ONCE per process (app.Init registers on
// Go's global FlagSet); stop = the Android process dies. Why it must not run in Dashie's process: the relay structure's
// own-process CONSTRAINT (log.Fatal api.go:107, os.Exit api.go:261 + onvif.go:111, syscall.Exec api.go:278).
package main

import "C"

import (
	"os"
	"sync"

	"github.com/AlexxIT/go2rtc/internal/api"
	"github.com/AlexxIT/go2rtc/internal/api/ws"
	"github.com/AlexxIT/go2rtc/internal/app"
	"github.com/AlexxIT/go2rtc/internal/rtsp"
	"github.com/AlexxIT/go2rtc/internal/streams"
	"github.com/AlexxIT/go2rtc/internal/webrtc"
)

var once sync.Once

// Go2rtcStart starts go2rtc with configYaml (raw YAML/JSON, never a file: config.go:65). 0 = started now, 1 = this
// process already started it (a second call is refused, not re-run).
//
//export Go2rtcStart
func Go2rtcStart(configYaml *C.char) C.int {
	result := C.int(1)
	once.Do(func() {
		app.Version = "1.9.14-dashie"
		os.Args = []string{"go2rtc", "-config", C.GoString(configYaml)}
		app.Init()
		api.Init()
		ws.Init()
		streams.Init()
		rtsp.Init()
		webrtc.Init()
		result = 0
	})
	return result
}

func main() {}
