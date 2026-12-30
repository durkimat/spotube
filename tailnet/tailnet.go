// SpottyFly, a fork of Spotube. Licensed under the GNU Affero General Public License v3 or later.

// Package tailnet joins the app to a Tailscale network by itself, with no Tailscale app and no
// VPN permission, and carries connections from a port on the phone to one address on that network.
package tailnet

import (
	"context"
	"errors"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

// Phone is what only the app can tell: Android doesn't let an app's native code list the network
// interfaces. One per line: name|index|mtu|up,loopback,pointtopoint|address/bits,address/bits
type Phone interface {
	Interfaces() string
}

// Node is this phone's place on the network.
type Node struct {
	server    *tsnet.Server
	mu        sync.Mutex
	listeners []net.Listener
}

func interfaces(phone Phone) ([]netmon.Interface, error) {
	var found []netmon.Interface
	for _, line := range strings.Split(phone.Interfaces(), "\n") {
		part := strings.Split(line, "|")
		if len(part) != 5 {
			continue
		}
		index, _ := strconv.Atoi(part[1])
		mtu, _ := strconv.Atoi(part[2])
		var flags net.Flags
		for _, flag := range strings.Split(part[3], ",") {
			switch flag {
			case "up":
				flags |= net.FlagUp | net.FlagRunning
			case "loopback":
				flags |= net.FlagLoopback
			case "pointtopoint":
				flags |= net.FlagPointToPoint
			}
		}
		var addresses []net.Addr
		for _, one := range strings.Split(part[4], ",") {
			if ip, network, err := net.ParseCIDR(one); err == nil {
				network.IP = ip
				addresses = append(addresses, network)
			}
		}
		found = append(found, netmon.Interface{
			Interface: &net.Interface{Index: index, MTU: mtu, Name: part[0], Flags: flags},
			AltAddrs:  addresses,
		})
	}
	if len(found) == 0 {
		return nil, errors.New("no network interfaces")
	}
	return found, nil
}

// Start joins the network, or comes back to it: authKey is only needed the first time.
// controlURL is empty for Tailscale's own service.
func Start(stateDir, hostname, authKey, controlURL string, phone Phone) (*Node, error) {
	// Nothing about what the phone does is sent to Tailscale's log servers.
	os.Setenv("TS_NO_LOGS_NO_SUPPORT", "true")
	// Android gives the library no folder of its own, and it stops the app if it finds none.
	if err := os.MkdirAll(stateDir, 0o700); err != nil {
		return nil, err
	}
	os.Setenv("TS_LOGS_DIR", stateDir)
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) { return interfaces(phone) })
	server := &tsnet.Server{
		Dir:        stateDir,
		Hostname:   hostname,
		AuthKey:    authKey,
		ControlURL: controlURL,
		Logf:       func(string, ...any) {},
		UserLogf:   func(string, ...any) {},
	}
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()
	if _, err := server.Up(ctx); err != nil {
		server.Close()
		return nil, err
	}
	// Also reach addresses that another machine on the network offers a way to (a home LAN).
	if local, err := server.LocalClient(); err == nil {
		local.EditPrefs(ctx, &ipn.MaskedPrefs{Prefs: ipn.Prefs{RouteAll: true}, RouteAllSet: true})
	}
	return &Node{server: server}, nil
}

// Proxy listens on a port of the phone's own as a web proxy whose connections go over the
// network, and only to target ("host:port"): nothing else on the phone can use it to get further.
// It answers with the port.
func (n *Node) Proxy(target string) (int, error) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	dial := func(ctx context.Context, network, address string) (net.Conn, error) {
		if address != target {
			return nil, errors.New("not the address this is for")
		}
		return n.server.Dial(ctx, network, address)
	}
	plain := &http.Transport{DialContext: dial}
	forward := &httputil.ReverseProxy{Rewrite: func(*httputil.ProxyRequest) {}, Transport: plain, FlushInterval: -1}
	server := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodConnect {
			forward.ServeHTTP(w, r)
			return
		}
		tunnel(w, r, dial)
	})}
	n.mu.Lock()
	n.listeners = append(n.listeners, listener)
	n.mu.Unlock()
	go server.Serve(listener)
	return listener.Addr().(*net.TCPAddr).Port, nil
}

// tunnel carries an encrypted (https) connection through untouched.
func tunnel(w http.ResponseWriter, r *http.Request, dial func(context.Context, string, string) (net.Conn, error)) {
	ctx, cancel := context.WithTimeout(r.Context(), 20*time.Second)
	defer cancel()
	far, err := dial(ctx, "tcp", r.Host)
	if err != nil {
		http.Error(w, "could not reach it", http.StatusBadGateway)
		return
	}
	defer far.Close()
	hijacker, ok := w.(http.Hijacker)
	if !ok {
		http.Error(w, "cannot tunnel", http.StatusInternalServerError)
		return
	}
	near, buffered, err := hijacker.Hijack()
	if err != nil {
		return
	}
	defer near.Close()
	if _, err := near.Write([]byte("HTTP/1.1 200 Connection established\r\n\r\n")); err != nil {
		return
	}
	done := make(chan struct{}, 2)
	go func() { io.Copy(far, buffered); done <- struct{}{} }()
	go func() { io.Copy(near, far); done <- struct{}{} }()
	<-done
}

// Addresses is this phone's own addresses on the network.
func (n *Node) Addresses() string {
	v4, v6 := n.server.TailscaleIPs()
	return v4.String() + " " + v6.String()
}

// Stop leaves the network until the next Start.
func (n *Node) Stop() {
	n.mu.Lock()
	defer n.mu.Unlock()
	for _, listener := range n.listeners {
		listener.Close()
	}
	n.server.Close()
}
