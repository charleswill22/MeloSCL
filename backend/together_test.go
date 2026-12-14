package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"time"

	"github.com/gorilla/websocket"

	"github.com/aarush-io/melo/backend/protocol"
)

type roomMembership struct {
	Code  string                 `json:"code"`
	Token string                 `json:"token"`
	You   map[string]interface{} `json:"you"`
	Party map[string]interface{} `json:"party"`
}

func postJSON(t *testing.T, target string, body string, token string) (*http.Response, []byte) {
	t.Helper()
	req, _ := http.NewRequest(http.MethodPost, target, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	res, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatalf("POST %s failed: %v", target, err)
	}
	var buf bytes.Buffer
	_, _ = buf.ReadFrom(res.Body)
	res.Body.Close()
	return res, buf.Bytes()
}

func createRoom(t *testing.T, ts *httptest.Server, body string) roomMembership {
	t.Helper()
	res, raw := postJSON(t, ts.URL+"/api/parties", body, "")
	if res.StatusCode != http.StatusCreated {
		t.Fatalf("create: status %d: %s", res.StatusCode, raw)
	}
	var m roomMembership
	if err := json.Unmarshal(raw, &m); err != nil {
		t.Fatalf("create: %v", err)
	}
	return m
}

func joinRoom(t *testing.T, ts *httptest.Server, code, device string) roomMembership {
	t.Helper()
	res, raw := postJSON(t, ts.URL+"/api/parties/"+code+"/join",
		`{"userId":"`+device+`","deviceId":"`+device+`","displayName":"`+device+`"}`, "")
	if res.StatusCode != http.StatusOK {
		t.Fatalf("join: status %d: %s", res.StatusCode, raw)
	}
	var m roomMembership
	_ = json.Unmarshal(raw, &m)
	return m
}

func dialRoom(t *testing.T, ts *httptest.Server, code, token string) *websocket.Conn {
	t.Helper()
	u, _ := url.Parse(ts.URL)
	u.Scheme = "ws"
	u.Path = "/ws/parties/" + code
	headers := http.Header{}
	headers.Set("Authorization", "Bearer "+token)
	ws, _, err := websocket.DefaultDialer.Dial(u.String(), headers)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	return ws
}

// readUntil reads frames until one of type [kind] arrives.
func readUntil(t *testing.T, ws *websocket.Conn, kind string) map[string]interface{} {
	t.Helper()
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		_ = ws.SetReadDeadline(deadline)
		var frame map[string]interface{}
		if err := ws.ReadJSON(&frame); err != nil {
			t.Fatalf("waiting for %s: %v", kind, err)
		}
		if frame["type"] == kind {
			return frame
		}
	}
	t.Fatalf("no %s frame", kind)
	return nil
}

func TestRoomIsHostOnlyAndNamed(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	host := createRoom(t, ts, `{"userId":"h","deviceId":"h","displayName":"Host","name":"  Friday night  ","discoverable":true}`)
	if host.Party["name"] != "Friday night" {
		t.Fatalf("expected trimmed room name, got %v", host.Party["name"])
	}
	if host.Party["hostOnlyControl"] != true || host.Party["discoverable"] != true || host.Party["guestsCanQueue"] != true {
		t.Fatalf("unexpected room policy: %v", host.Party)
	}

	guest := joinRoom(t, ts, host.Code, "g")
	ws := dialRoom(t, ts, host.Code, guest.Token)
	defer ws.Close()
	readUntil(t, ws, protocol.FrameWelcome)

	// A guest may not move the music...
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "pause"})
	if frame := readUntil(t, ws, protocol.FrameError); frame["error"] != "host_only" {
		t.Fatalf("expected host_only, got %v", frame)
	}
	// ...but may add a song while the host allows it.
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "queueAdd",
		"tracks": []interface{}{map[string]interface{}{"videoId": "spotify:track:1", "title": "One", "album": "First"}}})
	queue := readUntil(t, ws, protocol.FrameQueue)["queue"].(map[string]interface{})
	items := queue["items"].([]interface{})
	if len(items) != 1 || items[0].(map[string]interface{})["album"] != "First" {
		t.Fatalf("expected the guest's song in the queue, got %v", queue)
	}
	// Nor may a guest end the room.
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "end"})
	if frame := readUntil(t, ws, protocol.FrameError); frame["error"] != "host_only" {
		t.Fatalf("expected host_only for end, got %v", frame)
	}
}

func TestGuestQueueingCanBeTurnedOff(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	host := createRoom(t, ts, `{"userId":"h","deviceId":"h","displayName":"Host","guestsCanQueue":false}`)
	guest := joinRoom(t, ts, host.Code, "g")
	ws := dialRoom(t, ts, host.Code, guest.Token)
	defer ws.Close()
	readUntil(t, ws, protocol.FrameWelcome)
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "queueAdd",
		"tracks": []interface{}{map[string]interface{}{"videoId": "x"}}})
	if frame := readUntil(t, ws, protocol.FrameError); frame["error"] != "host_only" {
		t.Fatalf("expected host_only, got %v", frame)
	}
}

func TestDiscoverableListing(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	open := createRoom(t, ts, `{"userId":"a","deviceId":"a","displayName":"Ana","name":"Open room","discoverable":true}`)
	createRoom(t, ts, `{"userId":"b","deviceId":"b","displayName":"Ben","name":"Private room"}`)

	res, err := http.Get(ts.URL + "/api/parties")
	if err != nil || res.StatusCode != http.StatusOK {
		t.Fatalf("list failed: %v", err)
	}
	var body struct {
		Rooms []map[string]interface{} `json:"rooms"`
	}
	_ = json.NewDecoder(res.Body).Decode(&body)
	res.Body.Close()
	found := false
	for _, room := range body.Rooms {
		if room["name"] == "Private room" {
			t.Fatal("a private room must not be listed")
		}
		if room["code"] == open.Code {
			found = true
			if room["hostName"] != "Ana" || room["memberCount"].(float64) != 1 {
				t.Fatalf("unexpected listing: %v", room)
			}
			if _, leaks := room["token"]; leaks {
				t.Fatal("listing must not carry tokens")
			}
		}
	}
	if !found {
		t.Fatalf("discoverable room missing from %v", body.Rooms)
	}
}

func TestHostEndsRoom(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	host := createRoom(t, ts, `{"userId":"h","deviceId":"h","displayName":"Host"}`)
	guest := joinRoom(t, ts, host.Code, "g")
	hostWS := dialRoom(t, ts, host.Code, host.Token)
	defer hostWS.Close()
	guestWS := dialRoom(t, ts, host.Code, guest.Token)
	defer guestWS.Close()
	readUntil(t, hostWS, protocol.FrameWelcome)
	readUntil(t, guestWS, protocol.FrameWelcome)

	_ = hostWS.WriteJSON(map[string]interface{}{"type": "control", "action": "end"})
	if bye := readUntil(t, guestWS, protocol.FrameBye); bye["reason"] != "ended" {
		t.Fatalf("expected ended, got %v", bye)
	}
	if res, _ := postJSON(t, ts.URL+"/api/parties/"+host.Code+"/join", `{"userId":"z","deviceId":"z","displayName":"Z"}`, ""); res.StatusCode != http.StatusNotFound {
		t.Fatalf("an ended room must not be joinable, got %d", res.StatusCode)
	}
}

func TestHostLeavingEndsRoom(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	host := createRoom(t, ts, `{"userId":"h","deviceId":"h","displayName":"Host"}`)
	guest := joinRoom(t, ts, host.Code, "g")
	guestWS := dialRoom(t, ts, host.Code, guest.Token)
	defer guestWS.Close()
	readUntil(t, guestWS, protocol.FrameWelcome)

	if res, raw := postJSON(t, ts.URL+"/api/parties/"+host.Code+"/leave", "", host.Token); res.StatusCode != http.StatusOK {
		t.Fatalf("leave: %d %s", res.StatusCode, raw)
	}
	if bye := readUntil(t, guestWS, protocol.FrameBye); bye["reason"] != "ended" {
		t.Fatalf("expected ended, got %v", bye)
	}
}

func TestHostAnchorsItsOwnPosition(t *testing.T) {
	ts := setupTestServer()
	defer ts.Close()

	host := createRoom(t, ts, `{"userId":"h","deviceId":"h","displayName":"Host"}`)
	ws := dialRoom(t, ts, host.Code, host.Token)
	defer ws.Close()
	welcome := readUntil(t, ws, protocol.FrameWelcome)
	serverMs := int64(welcome["serverMs"].(float64))

	anchor := serverMs - 2000
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "play", "positionMs": 30000, "anchorMs": anchor})
	playback := readUntil(t, ws, protocol.FrameState)["playback"].(map[string]interface{})
	if int64(playback["anchorMs"].(float64)) != anchor || int64(playback["positionMs"].(float64)) != 30000 {
		t.Fatalf("expected the host's anchor, got %v", playback)
	}
	// An anchor far from the server's clock is ignored in favour of the lead.
	_ = ws.WriteJSON(map[string]interface{}{"type": "control", "action": "seek", "positionMs": 1000, "anchorMs": serverMs - 3_600_000})
	playback = readUntil(t, ws, protocol.FrameState)["playback"].(map[string]interface{})
	if int64(playback["anchorMs"].(float64)) < serverMs {
		t.Fatalf("a stale anchor must be ignored, got %v", playback)
	}
}
