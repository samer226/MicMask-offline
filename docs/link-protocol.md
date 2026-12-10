# MicMask Link v1 protocol specification

> Status: v1 (first version finalized 2026-11-28). Implementation: `app/src/main/kotlin/com/taocrypt/micmask/link/MmLink*.kt` (pure Kotlin, no Android dependency);
> the desktop app (`desktop/`) copies these source files unchanged at build time and compiles them, so both ends run the same code. Unit tests: `tools/linktest/` (run standalone with kotlinc).
> The MicYou-compatible protocol (`MicYouWire.kt`, `LinkNet.kt`) is kept as it was and is still offered as an option.
>
> Revision of 2026-11-28 (2.1.1-alpha.13): the wire format is **unchanged** (still v1, old and new versions interoperate); only implementation behavior changed: UDP datagram limit of 1200 bytes, UDP fallback / keep-alive / mid-session fallback to TCP, listening on all network adapters and showing their addresses, classification of connection failures, auto-connect by device ID. See §2.1, §6, §11.
>
> Second revision of 2026-11-28 (2.1.1-alpha.13, phone13): the wire format is **still unchanged**; not a single frame or field changed. Only one CAPS capability bit was added and implementation behavior adjusted, and old versions can still connect:
> - A new CAPS capability bit `16 = CAP_PREF_RX`: the codec becomes "receiver's preference first" (§5.1); CAPS may be resent mid-session, used for both directions on one session (§5.2);
> - The meaning of STATS.bufMs is spelled out (§5.3); the receive buffer target adapts to jitter / TCP / underruns, with drift trimming and PLC (§7);
> - The server no longer requires UDP source IP = TCP peer (fixes UDP never working when EasyTier and the like proxy TCP, §6); the heartbeat timeout adapts to RTT; a backlog in the TCP send queue drops old audio (§7.1);
> - QR code pairing (§12); the Tailscale plugin reserves the interface `TsBridge` (§13).
>
> 2026-11-30 round 5 (after 2.1.1, unreleased): the wire format is **still v1**; only two CAPS capability bits and one inner message were added, which old versions ignore:
> - CAPS `32 = CAP_VC_NODE` (this end has "Change voice for others" on), `64 = CAP_VC_REQ` (asks the peer to change the voice); inner message `0x27 VC` (inference node state); for the inference node see §14;
> - Drift trimming now shortens the wait according to the deviation, and voiced segments use WSOLA-style smooth splicing (§7), so with continuous music the buffer no longer rises to the hard limit; the desktop receive buffer now uses the shared `MmPlayout`;
> - Tailscale: the plugin node interface was renamed `ts.TsNode`, and the adapter layer `ts.TsLinkAdapter` sits on the plugin side, shared by both ends (§13).

## 1. Goals and scope

- Real-time audio transfer over a LAN, phone ↔ PC and phone ↔ phone, **bidirectional**: on one session either end can send and also receive (declared by CAPS).
- Encrypted by default: someone who does not know the pairing code cannot connect, and passive eavesdropping hears nothing.
- 48 kHz mono, one frame per 10 ms (480 samples), matching the beat of the phone-side shell main loop.
- Selectable codec: Opus (default) or PCM s16le.

## 2. Roles, ports and discovery

| Item | Value |
|---|---|
| Listener (server) | The end with "Receive" on: shows a 6-digit pairing code |
| Initiator (client) | The end that picks a device and enters the pairing code |
| Port | Same number for TCP and UDP, default **47310** |
| mDNS service type | `_micmask._tcp` (instance name = device name, such as `MicMask-<model>`, `MicMask-PC-<hostname>`) |
| mDNS TXT | `app=micmask`, `v=<highest protocol version>`, `plat=android|windows`, `id=<first 4 bytes of the device ID in hex>` |
| USB | The PC runs `adb reverse tcp:47310 tcp:47310` and the phone connects to `127.0.0.1`; adb reverse forwards only TCP, so audio goes over TCP then (see §6) |

The listener binds both TCP and UDP to **0.0.0.0 (dual-stack wildcard address)**, so every adapter can connect: Wi-Fi, hotspot, USB network adapters, and VPN / virtual adapters (EasyTier, Tailscale, ZeroTier and so on).

### 2.1 Crossing subnets / overlay networks (EasyTier, Tailscale, ZeroTier)

- mDNS only works within one link, so devices cannot be found across subnets or through a tunnel; **type the peer's IP by hand** (the phone's Receive page "This device's addresses" lists the addresses of all adapters annotated with interface name and type, with VPN addresses marked separately; on Android all third-party VPNs are called `tunN`, so they are inferred from the subnet: `100.64.0.0/10` → Tailscale, `10.144.144.0/24` → EasyTier default subnet, `zt*` → ZeroTier).
- Manual address formats: `host`, `host:port`, `[IPv6]:port`, bare IPv6.
- For tunnel addresses (non-RFC 1918 private, CGNAT, the EasyTier default subnet, host names) the connect timeout is relaxed to 6 s (3 s on a LAN) and the handshake timeout to 8 s (5 s on a LAN), because the first packet on a relay / hole-punched path may take several seconds.
- Common failure cause (inferred, not measured): Windows classifies the virtual adapter as a "public network" and the firewall does not allow inbound TCP/UDP 47310 (shows up as a connection timeout).

A listener serves only one session at a time; after a new session completes its handshake it takes over the old one (the old session receives BYE "taken over by a new connection").

## 3. TCP frames

```
frame = u16 BE length L (= 1 + content length, <= 65535) | u8 type | content (L-1 bytes)
```

| Type | Name | Direction | Content |
|---|---|---|---|
| 0x01 | HELLO | once from each side | See §4.1 (plaintext) |
| 0x02 | PAKE | once from each side | SPAKE2 message: P-256 uncompressed point, 65 bytes (plaintext) |
| 0x03 | CONFIRM | once from each side | HMAC-SHA256 confirmation value, 32 bytes (plaintext) |
| 0x10 | SEALED | after the handshake | `u64 BE counter | AES-GCM(inner message)‖tag16`, AAD = type byte 0x10 |
| 0x7F | ERROR | any time | `u8 error code | u8 length | UTF-8 description` (plaintext, disconnect right after sending) |

Error codes: 1 = incompatible version, 2 = wrong pairing code, 3 = busy / locked (too many wrong pairing codes), 4 = protocol error.

## 4. Handshake

```
Client A                                   Server B
HELLO(a) ───────────────────────────────▶
          ◀─────────────────────────────── HELLO(b, connId)
PAKE(pA) ───────────────────────────────▶
          ◀─────────────────────────────── PAKE(pB)
CONFIRM(cA) ────────────────────────────▶  verify cA; wrong → ERROR(2)
          ◀─────────────────────────────── CONFIRM(cB)
verify cB; after that both sides send only SEALED
SEALED{CAPS} ◀──────────────────────────▶ SEALED{CAPS}
```

### 4.1 HELLO and version negotiation

```
HELLO = "MMLK"(4) | minVer u8 | maxVer u8 | deviceId(16) | name(u8 length + UTF-8) | platform(u8 length + UTF-8)
      | nonce(16, random) | connId u32 (assigned by the server, non-zero; the client fills 0) | needCode u8 (always 1 in v1)
```

- Negotiated version = `min(both maxVer)`; if it is less than `max(both minVer)` they are incompatible → ERROR(1). In v1, min = max = 1.
- A future v2 can raise maxVer to 2 while keeping minVer at 1, and old clients can still connect (running as v1).
- `deviceId`: generated randomly the first time each device runs and saved (phone prefs `link_dev_id`, PC `%APPDATA%\MicMask\desktop.properties`).

### 4.2 SPAKE2 pairing (RFC 9382)

- Suite: **P256-SHA256-HKDF-HMAC**; M and N are the P-256 points given in RFC 9382 §6; h = 1.
- A = client, B = server; identities idA / idB = the deviceId of each side (16 bytes).
- Password w: `w = OS2IP(HKDF-SHA256(ikm = 6-digit pairing code ASCII, salt = "MicMask Link v1 pairing", info = "w", L = 64)) mod n`.
  (RFC 9382 allows choosing the MHF; the password has only about 20 bits, so a slow hash adds little; 64 bytes are taken and reduced mod n to remove bias.)
- `pA = x·G + w·M`, `pB = y·G + w·N`; `K = h·x·(pB − w·N) = h·y·(pA − w·M)`.
- `TT = len(idA)‖idA‖len(idB)‖idB‖len(pA)‖pA‖len(pB)‖pB‖len(K)‖K‖len(w)‖w` (len is 8 bytes little-endian, w is 32 bytes big-endian).
- `Ke‖Ka = SHA-256(TT)`; `KcA‖KcB = HKDF(Ka, salt = empty, info = "ConfirmationKeys"‖"MicMask Link v1", L = 32)`;
  `cA = HMAC(KcA, TT)`, `cB = HMAC(KcB, TT)`.
- The implementation has been verified item by item against the first test vector in RFC 9382 Appendix B (pA, pB, K, Ke, cA, cB; see `tools/linktest`).

Security: a passive eavesdropper cannot obtain Ke; an active attacker can verify only one guess per connection (10⁻⁶). The server **locks for 60 seconds after 5 wrong pairing codes in a row** (ERROR 3), limiting the online guessing rate.
The pairing code is stored on the receiving end and can be changed with "Change" on the page; the sending end remembers the last successful pairing code by device name and fills it in automatically next time.

### 4.3 Session keys

```
OKM = HKDF-SHA256(ikm = Ke, salt = nonceA‖nonceB, info = "MicMask Link v1 keys", L = 64)
c2s control = OKM[0:16]   s2c control = OKM[16:32]   c2s audio = OKM[32:48]   s2c audio = OKM[48:64]
```

All are AES-128-GCM with nonce = `00 00 00 00 ‖ 64-bit counter (big-endian)`. Each key is used in only one direction and one channel, with a monotonically increasing counter that is never reused.
The receiver uses a 64-packet sliding window against replay (control by the SEALED counter, UDP by pn).

## 5. Inner messages (inside SEALED)

| Type | Name | Content |
|---|---|---|
| 0x20 | CAPS | `flags u32 | preferred codec u8 | Opus bitrate u32 | samples per frame u16 (=480)` |
| 0x21 | PING | `u64 send time in ms` |
| 0x22 | PONG | echoes the PING time back → used to compute RTT |
| 0x23 | STATS | `RTT u16 | jitter f32 ms | loss rate f32 | receive buffer u16 ms | latency estimate u16 ms` (sent every second by the end receiving audio) |
| 0x24 | BYE | `u8 length + UTF-8 reason` |
| 0x25 | AUDIO | When audio goes over TCP: `seq u32 | ts u32 | codec u8 | flags u8 | sample count u16 | data` |
| 0x26 | UDP_OK | Sent by the client after it receives a UDP probe reply, telling the server "UDP works both ways" |
| 0x27 | VC | Inference node state (round 5, node → requester, about every 2 s): `state u8 (0 off / 1 loading / 2 running / 3 failed / 4 busy) | CPU% u16 | temperature×10+1000 u16 | inference latency ms u16 | return buffer ms u16 | voice name str8 | thermal state+1 u8 (optional, 0 = unknown)` |

CAPS flags: `1 = this end will send audio`, `2 = this end wants to receive audio`, `4 = supports Opus`, `8 = supports PCM` (both ends of v1 must support PCM), `16 = CAP_PREF_RX` (this end's "preferred codec" is also its receive preference; new versions always set it since 2.1.1-alpha.13), `32 = CAP_VC_NODE`, `64 = CAP_VC_REQ` (round 5, see §14).
When the peer has not declared "wants to receive", the sender does not send audio. Unknown inner message types and unknown capability bits are always ignored (forward compatible).

### 5.1 Send codec: receiver's preference first

Implementation: `MmCaps.pickCodec(sender, receiver, followReceiver)`.

| Case | Send codec |
|---|---|
| Either side does not support Opus | PCM |
| Sender "follows" (`MmLinkConfig.followPeerCodec = true`, the default) and the receiver carries `CAP_PREF_RX` | The receiver's preferred codec |
| Sender uses "fixed codec" (`followPeerCodec = false`), or the receiver is an old version (no `CAP_PREF_RX`) | The sender's own preferred codec (the original v1 rule) |

- Compatibility: an old sender does not know `CAP_PREF_RX` and sends by its own preference as before; the receiving end can decode both codecs, so any combination of old and new produces sound.
- Changing the codec mid-session: `MmSession.setTxCodec(codec)` (public method; when the peer does not support Opus only PCM is possible). The desktop app no longer needs reflection to change `txCodec`.
- The phone's "Advanced › Codec preference" = this device's preferCodec: when this device receives, it tells the peer to send by it; when this device sends, it follows the receiver by default.

### 5.2 Both directions on one session (CAPS can be resent)

- Either end may send CAPS again during the session (`MmSession.updateIntent(intent)`), and the peer goes by the latest one (old versions already updated `peerCaps` whenever they received CAPS, so this is compatible).
- Usage: when the phone's send connection is established and "Receive" is also on, CAPS declares `send + receive`; later toggling "Receive" resends CAPS. If the peer (PC) also wants to send to the phone, it **can send directly on this session** without building a connection in the reverse direction.
- When the receiver gets audio from two sessions at once (the peer both connected to this device's "Receive" and sends back on this device's send connection), it uses only the path that is producing sound (switching only after 300 ms without a new packet) and does not mix them.
- Phone audio source rules (loop prevention): while receive injection is in progress, sending takes the **real mic** recorded by the injection service (not the pre-injection output, otherwise the received sound would be sent back); while its own voice changing is running it takes the pre-injection output; when neither is on, the app records the raw microphone itself. When Normal mode plays through the speaker, the speaker sound is picked up by the microphone (echo), and the UI prompts to wear headphones.

### 5.3 Meaning of STATS.bufMs

- `bufMs` = **the amount of audio on the receiving end that has not yet been played / injected** (milliseconds): jitter buffer + this end's output queue (for phone injection, the injection service's output ring buffer; for speaker output, the playback buffer); it excludes data in flight on the network and the sound card hardware buffer.
- Since 2.1.1-alpha.13 it takes the **lowest water level (trough) over the last 1 second** and not the instantaneous value: the instantaneous value jumps in a sawtooth as packets arrive, while the trough reflects "how much extra has accumulated" (drift / backlog). Old versions used the value at the sampling instant.
- 0 = no sound yet or cannot be measured. `latencyMs` = bufMs + RTT/2 + 10 (an estimate).
- The sending end should look only at the **relative change** of bufMs to judge drift (for example far above the lowest value seen in this session) and should not compare it with a fixed threshold; the receiving end trims by itself (§7), and the sender's catching up is only an aid.

## 6. UDP

```
header (plaintext, used as AAD) = "MA"(2) | ver u8 (=1) | type u8 | connId u32 | pn u32 (increments per direction, used as the GCM counter)
audio (type 1)    = header | seq u32 | ts u32 | codec u8 | flags u8 | sample count u16 | AES-GCM(encoded data)‖tag16      (AAD = first 24 bytes)
probe (type 2) / reply (type 3) = header | AES-GCM(u64 send time in ms)‖tag16
```

- Audio uses the "audio" keys (directions as above); PCM at 10 ms per packet = 24 + 960 + 16 = 1000 bytes, Opus about 55 bytes per packet.
- **The total datagram length is limited to 1200 bytes** (including the plaintext header, ciphertext and tag; `MmLink.MAX_UDP_DATAGRAM`): after the 48-byte IPv6 + UDP headers it stays within 1280 (Tailscale's MTU, which is also the IPv6 minimum MTU), and EasyTier / ZeroTier tunnels have a larger MTU. All existing v1 frames satisfy this and need no splitting; if an over-long frame ever appears, the sender sends it over the TCP inner AUDIO instead.
- Audio goes over TCP inner AUDIO first from the moment the handshake completes, and switches to UDP only after UDP is established, so UDP not working does not cause silence.
- Client probe cadence: for the first **1.5 s** after the handshake, one probe every 0.5 s; with no reply within 1.5 s it concludes "UDP not working for now" (stated in the log, audio continues over TCP), then probes at a low rate every 2 s, and switches to UDP automatically once it works.
- After a reply is received, a TCP inner UDP_OK is sent and both sides switch audio to UDP; the client then sends a keep-alive probe every 1 s. If there is no reply for **3.5 s** in a row (tunnel switch, NAT mapping expired) → client audio goes back to TCP; when replies resume → switch back to UDP and resend UDP_OK.
- Server: after UDP_OK, if at least 2 keep-alive probes have been received (meaning the peer is a new version that keeps alive), then when no probe is received for 3.5 s in a row it switches this end's audio to the client back to TCP; when UDP_OK is received again it switches back to UDP. Old clients no longer probe after UDP is established, so the server does not judge by that, and the behavior is the same as in old versions.
- The server accepts datagrams that **pass authentication** (connId matches + AES-GCM verifies + replay window) and uses the most recent authenticated source address as the reply address (adapting to NAT / port changes).
  Since 2.1.1-alpha.13 it **no longer requires source IP = TCP peer**: measured (PC log, EasyTier 10.126.126.x), when the PC was receiving the handshake showed the peer as `10.126.126.1`, which is the PC's own EasyTier address, meaning that EasyTier proxied TCP on the PC side (the source was replaced by the local address) while the UDP source was still the phone's `10.126.126.5`; the old rule dropped all of the phone's UDP probes, showing up as "UDP never works, TCP all the way" (inferred, based on the peer address in the handshake log; Tailscale userspace and various port forwards behave the same way). Security is unchanged: a forged datagram cannot pass GCM authentication.
  The first time a probe arrives from a source different from the TCP peer, a log line explains it. The client's "UDP not working" log includes the number of probes sent / received and the target address, to tell apart "cannot send", "the other side did not reply" and "the reply was blocked by a firewall".
- A probe packet is 36 bytes, an Opus frame about 60-160 bytes and PCM 1000 bytes, all below EasyTier's default MTU (1380) and Tailscale's (1280), so MTU is not the cause of UDP not working (inferred). When it still does not work, the most common cause is that the PC firewall does not allow inbound UDP 47310 (Windows classifies virtual adapters as a "public network").
- When UDP does not work (firewall, AP isolation, USB adb reverse), audio goes over TCP inner AUDIO; functionality is unchanged with somewhat worse jitter tolerance.
- `seq`: the audio frame sequence number (separate from pn; probe packets do not use seq); `ts`: the sender's 48 kHz sample count, used by the receiver to compute jitter.

## 7. Receive processing

- Reordering: `SeqReorder` (the same one as in the MicYou-compatible path): a gap waits for 3 packets (30 ms) before it is judged lost; packets earlier than expected are dropped; a large sequence jump is treated as a peer restart.
- Loss compensation: Opus uses the **in-band FEC** of the first packet after the gap to recover the last frame, and the decoder **PLC** for earlier ones, filling at most 5 frames; PCM just skips (handled by the buffer).
- Jitter: `JitterMeter` (RFC 3550 style).
- Buffer target level (`MmBufTarget`, the control law shared by both ends, 2.1.1-alpha.13):
  - UDP: clamp(2.5 × jitter + 30, lower limit, upper limit); the phone uses 60-140 ms;
  - TCP (UDP not working, USB, tunnels): clamp(3 × jitter + RTT, lower limit, upper limit), phone 100-200 ms; losing a TCP segment waits for one retransmission (about 1 RTT) before the following packets arrive together, so the buffer must at least cover one retransmission;
  - Underrun compensation: +15 ms per underrun (at most +80), and after 20 s without an underrun it falls back 5 ms every 5 s; a rising target takes effect immediately, and lowering is at most 10 ms every 5 s.
  - Phone injection path: the target changes the shell-side prebuffer (20-400 ms) in real time through the injection service's `TX_LINK` subcommand 4; the speaker path sets it directly on the playback buffer.
- Drift trimming (`MmDriftCtl`, round 5 revision): the buffer level window is settled once per second. Lowest level > target + 10 ms (persistently over, not a single burst) → plan to drop deviation × 3/4 (rounded to 10 ms, at least 10, at most 40 ms per window);
  highest level < target and lowest level < target − 20 ms (persistently low) → plan to fill (target − lowest level)/2 (10-40 ms). It is executed preferably on whole **low-energy 10 ms frames** (peak < −40 dBFS);
  when there is always sound (music, continuous speech) it waits at most: deviation >= 60 ms 1 frame, >= 35 ms 4 frames, >= 25 ms 10 frames, otherwise 30 frames (0.3 s), and then does a **smooth splice in the voiced segment** (`MmStretch`, WSOLA style):
  within 5-15 ms it finds the offset with the largest normalized cross-correlation with the current position and joins the two segments with a 5 ms raised-cosine crossfade; dropping = skipping that segment, filling = repeating that segment back; the offset falls on a whole number of periods of a periodic signal, so the seam is continuous with no hard jump.
  The pull model executes in `MmPlayout`; the push model (the phone injection path) uses `MmDriftPush`: drop = hold back the next frame and, when the next frame arrives, join the two frames into 20 ms − d; fill = splice back using the 10 ms of the previous frame already sent.
  Before round 5, voiced segments waited 1.5 s before being forced to drop 10 ms (at most 0.67 % catch-up speed), and with continuous music + 1 % drift the buffer rose to ~390 ms; now the same case gives about 90 ms, and at ±300 ppm it splices only once every 30-50 s (unit test `tools/linktest`).
  The phone injection service's own "trim when trough > prebuffer + 30 ms" is kept as a fallback.
- Playback buffer (`MmPlayout`, shared by phone speaker output and desktop receive; from round 5 the desktop keeps only its own target level rule): sound starts only after the target is accumulated, with a 2 ms fade-in; it drops / inserts according to the drift trimming above; on an underrun it appends a 10 ms "mirror decay" PLC after the existing tail (continuous with the previous sample and decaying linearly to 0, to avoid a hard-cut pop), then goes silent and prebuffers again; hard limit 500 ms.
- Heartbeat: both sides PING every second; timeout = max(5 s, 8 × the maximum RTT over the last 30 s), at least 10 s when audio goes over TCP, up to 20 s (`MmSession.heartbeatFor`). Receiving an authenticated UDP datagram also counts as the peer being alive.
  In measured logs the RTT occasionally reached 913 ms / 8073 ms (TCP retransmission on a tunnel), causing a false disconnect with the 5 s heartbeat; after a disconnect the phone sender reconnects automatically with a 1-30 s backoff as usual.

### 7.1 TCP send queue (implementation detail)

- All TCP frames enter the send queue first, and a writer thread writes the socket in order (so the SEALED counter order is unchanged); the caller (the audio thread) no longer blocks when TCP is stuck.
- When the audio in the queue exceeds 20 frames (200 ms), the oldest audio frames are dropped (control messages are not dropped). Dropped frames leave only a hole in the SEALED counter, which the receiver's 64-packet sliding window accepts as usual; the receiver goes through FEC/PLC by seq gaps.
- After the link recovers, the several seconds of audio that piled up while it was stuck are not sent all at once and turned into latency.

## 8. Codec parameters

- Opus: Concentus 1.0.2 (a pure Java port of libopus, BSD-3-Clause), 48 kHz mono, 10 ms, VOIP, default 48 kbps target (about 44 kbps measured), in-band FEC on, expected packet loss 10 %, DTX off, complexity 5.
- PCM: s16le, 960 bytes per frame, about 800 kbps. Suitable for USB / direct hotspot connections.

## 9. Relationship to the MicYou-compatible protocol

- The "Protocol" option at the top of the phone's Link page: **MicMask native (default)** / **MicYou compatible**. The compatible path (TCP 8554 + UDP 8555, `_micyou._tcp`, plaintext, PCM only) is unchanged.
- The two protocols use different ports and do not interfere with each other; only one can be used at a time (stop sending / receiving before switching).

## 10. Implementation details: connection failure classification and auto-connect (does not affect the wire format)

- Client connection failures have two layers: protocol errors throw `MmLinkException` (error codes 1-4, §3); network errors throw `MmConnectFail(kind, stage)`, where `stage` 0 = TCP connect, 1 = handshake, and `kind` is:
  timeout (1) / refused (2) / unreachable or host name resolution failed (3) / TCP connected but the peer does not reply to the handshake (4) / disconnected during the handshake (5) / other (9). `message` is a human-readable description, and the log separately records the stage and the original exception.
- Device identity = the `deviceId` in HELLO (16 bytes). The `id` in the mDNS TXT is its first 4 bytes in hex, used to recognize a saved device after its address changes.
- Phone "Auto connect" (on by default): when the app opens it resumes receiving (if the user did not turn it off manually last time) and tries the most recently successful saved receivers in turn (up to 3 devices, LAN connect timeout 1.5 s / tunnel 4 s); at the same time it searches mDNS for 20 seconds and recognizes devices whose address changed by `id` and connects to them;
  after a disconnect while sending it reconnects with a backoff of 1, 2, 4, 8, 15, 30 seconds (the backoff resets only after the connection has lasted over 30 s; it does not reconnect on wrong pairing code, version mismatch, the peer stopping actively, or being taken over by another device). The receiving end is the listener and is always waiting anyway, so after a disconnect the sender just reconnects; when the port is in use it reopens with a 5/10/20/30 second backoff.

## 11. Later (not implemented)

- Save the peer identity after pairing for code-free reconnection (needs a persistent public key and a signature in HELLO, v2).
- ASRC fine adjustment for clock drift (currently by whole-frame trimming / filling of low-energy frames + WSOLA splicing in voiced segments, round 5).
- The desktop app sending audio back on the phone's send connection (§5.2; the protocol and the phone side already support it, and the desktop side is implemented by desk3).

## 12. QR code pairing (2.1.1-alpha.13)

- After "Receive" is turned on, the receiving end's Link page shows a QR code with the content:
  `micmask://link?h=<addresses,…>&p=<port>&c=<pairing code>&id=<device ID, 32 hex digits>&n=<device name>`, with values URL-encoded (UTF-8).
  `h` is the addresses of all adapters of this device (the same as the "This device's addresses" list: LAN, hotspot, USB, VPN, IPv6; with the Tailscale plugin enabled it includes the tailnet address). Implementation: `MmPairUri` (pure Kotlin, shared by both ends).
- The sending end taps "Scan": the camera permission is requested on demand (denied → prompt to type by hand); after scanning it tries in the order "same /24 as this device > private LAN > tunnel / public > IPv6" (`MmNet.orderHosts`), and on connecting it saves by device ID (including the pairing code), after which auto connect works as usual.
- The QR code merely carries "address + pairing code" to the sending end; the handshake is still SPAKE2, and the security is the same as typing the pairing code by hand; a QR code is equivalent to the pairing code, so do not publish screenshots of it.
- Since 2.1.1-alpha.14 the QR code uses a compact form (`MmPairUri.encodeQr`): **field names unchanged, only optional fields omitted**: only `h` (IPv4, at most 4; IPv6 only when there is no IPv4) and `c` are included, `p` is omitted when it equals the default port, and `id` and `n` are omitted (after connecting, the device ID / name from the handshake are used for saving). Example: `micmask://link?h=192.168.1.8,10.144.144.5&c=012345`. Old parsers (a missing `p` uses the default port, a missing `id`/`n` is left empty) recognize it unchanged; the full form `encode()` is kept.
- Generation: zxing core 3.5.3 (alpha.13 error correction M; since alpha.14 error correction H, with the app icon in the middle on a rounded white background); scanning UI: zxing-android-embedded 4.3.0 (Camera1 preview, without introducing CameraX). Both are Apache-2.0.

## 13. Tailscale plugin interface (reserved in 2.1.1-alpha.13; both ends integrated in round 5)

Round 5: the plugin node interface is `com.taocrypt.micmask.ts.TsNode` (originally `ts.TsBridge`, renamed to avoid sharing a name with this section's `link.TsBridge`; JNI binds only `ts.TsNative`, and the library ABI is unchanged);
`ts.TsLinkAdapter` (`plugins/tailscale/kotlin/…/ts/TsBridge.kt`), which adapts the node to this section's interface, is shared by both ends: it recognizes tailnet addresses (100.64.0.0/10, fd7a:115c:a1e0::/48, *.ts.net, peer names),
exposes both TCP + UDP, caches the local ports of routed dials, and revokes them when disabled. The dependency direction is "plugin → protocol"; the protocol source does not depend on the plugin.

`TsBridge` (`MmLinkNet.kt`, pure Kotlin, shared by both ends) defaults to `TsBridge.None` (all empty, changing no behavior); once the plugin loads successfully it sets `TsBridge.current`:

| Method | Meaning | Hook point |
|---|---|---|
| `enabled` | Whether the plugin is working | Checked first at every place below |
| `tailnetAddrs()` | This device's tailnet addresses (100.64.0.0/10, fd7a:115c:a1e0::/48) | Merged into `MmNet.localAddrs()` → "This device's addresses" and the QR code |
| `expose(port)` / `unexpose(port)` | Expose the listening port (TCP + UDP, same number) to the tailnet (needed in userspace / tsnet mode; in kernel TUN mode just return true) | `MmLinkServer.start/stop` |
| `route(host, port)` | When connecting to a tailnet address, give the local proxy: TCP `tcpHost:tcpPort`, UDP `udpHost:udpPort` (null = do not forward UDP, audio goes over TCP); returning null = connect directly | `MmLinkClient.connect` |

Plugin download, library loading and implementation are provided by the plugin subtask and integrated last; implementation requirements: methods return quickly, do not throw, and are thread-safe.

## 14. Inference node: a strong phone changes the voice for a weak one (round 5)

Topology B (audio-link-plan.md §3.1 / §5): the weak phone only captures the original voice → the strong phone runs RVC with the current voice → sends it back to the weak phone → the weak phone injects it into the target app. It uses only the one existing MmLink session and adds no connection.

- The strong phone (node) turns on "Change voice for others" and turns on "Receive": the session's CAPS carries `CAP_VC_NODE`; when the peer requests, the intent additionally gets `CAP_SEND` (return on the same session).
- The weak phone (requester) turns on "Ask the other side to change the voice" and connects to the strong phone: CAPS carries `CAP_SEND | CAP_RECV | CAP_VC_REQ`; what it sends is the **original voice** (real mic).
  When the peer has not declared `CAP_VC_NODE` (old version or not turned on), the weak phone **does not send audio**, so that the original voice is not injected as ordinary Link audio; after the peer turns it on (CAPS resent mid-session) it starts automatically.
- Node: the received original voice is not injected / played on the speaker, but fed into a streaming RVC built in the app process with the current voice (each block 250-500 ms); the output arrives block by block, enters `MmPlayout` (target = block length + 80 ms), and is then sent back evenly on a 10 ms beat;
  about every 2 s it sends a `VC` state (load / temperature / inference latency / return buffer / voice). When this device's own live voice changing is running it replies `BUSY`; with no voice it replies `FAILED`.
- Weak phone: the returned audio goes through the receive path of the same session (§5.2 "both directions on one session") and is injected as ordinary receive (this device's "Receive" is turned on automatically to reuse the injection pipeline); every 10 s a latency estimate log line is written:
  capture 10 + RTT + node inference latency + node return buffer + this device's receive buffer.
- Compatibility: old versions ignore the two new capability bits and `0x27`; an old node = no `CAP_VC_NODE` → a new weak phone does not send the original voice; an old weak phone does not carry `CAP_VC_REQ` → a new node handles it as ordinary receive.

## 15. Round 6: latency marks, requester voiceprint, monitor stream (earpiece monitor), no encryption inside tunnels

All backward compatible: old versions ignore unknown capability bits and message types; new messages / new frames are sent only when both sides have declared the corresponding capability bit.

### 15.1 Inference node latency marks `M_VC_MARK = 0x28`
```
request (kind 0, requester → node) = u8 0x28 | u8 0 | u32 id | u64 t1 | u32 pos
reply   (kind 1, node → requester) = u8 0x28 | u8 1 | u32 id | u64 t1 | u32 pos | u64 t2 | u64 tRecv | u64 tInfer0 | u64 tInfer1 | u64 tSend | u64 t3 | u32 outPos | u8 flags
```
- About every 200 ms, while sending an audio frame, the requester sends a request: `pos` = the start sample position of this frame (sender ts), `t1` = the send time (requester millisecond clock).
- Node: `t2` the request was received; `tRecv` this stretch of original voice arrived (aligned by the ts of the received audio); `tInfer0/tInfer1` the inference block it belongs to started / finished output; `tSend` the corresponding voice-changed result was sent from the return buffer;
  `outPos` = its sample position in the node's return stream (node sender ts); `t3` = the reply was sent. `flags`: 1 = this block was judged silent by the silence gate / voiceprint gate (not inferred, silence returned directly), 2 = no inference block matched (engine dropped the block, etc.).
- The requester uses `outPos` to look up in its own receive records the time tBack at which it was "received"; clock offset θ = ((t2 − t1) + (t3 − t4)) / 2 (t4 = reply received), taking the control round trip with the shortest time within the last 30 s.
  Segments: uplink = tRecv − θ − t1; block assembly = tInfer0 − tRecv; inference = tInfer1 − tInfer0; return buffer = tSend − tInfer1; downlink = tBack − (tSend − θ); total = tBack − t1 (independent of θ).
- A reply is sent only after the node (`CAP_VC_NODE`) receives a request; an old node ignores the request, the requester has no samples, and the UI falls back to the estimate.

### 15.2 Requester voiceprint `M_VC_VP = 0x29`
`u8 0x29 | u8 on | f32 threshold | u16 dimension | dimension × f32` (L2-normalized CAM++ embedding, 192 dimensions). Sent to the node when the requester has the voiceprint gate on and has enrolled; before inference (after the silence gate) the node uses it to judge whether the speaker is the requester.

### 15.3 Monitor stream (earpiece monitor): `CAP_MON_REQ = 256`, `CAP_MON = 512`, audio flags `AF_MON = 1`
- When the sender has no voice-changed result to hear locally (it is not changing the voice on this device), it declares `CAP_MON_REQ` in CAPS; when the receiver supports it, it declares `CAP_MON` (new versions always declare it).
- When both have it, the receiver sends back the sound it received / actually delivered in 10 ms frames: the ordinary audio frame format with `flags = AF_MON`, **an independent seq**, `ts` = the position of this sound in the sender's stream (the position when the receiver received it),
  at a low-bitrate Opus (24 kbps; PCM if the peer does not support Opus). It is not restricted by the receiver's intent (whether it has `CAP_SEND`).
- Sender: `AF_MON` frames do not go into injection / the speaker but are handed to the monitor; it uses `ts` to look up the time this end originally sent that frame, which gives the monitor round trip (≈ end-to-end × 2).
- Voice changing by the peer does not need the monitor stream: what the node returns is already the voice-changed result.

### 15.4 No encryption inside tunnels: `CAP_PLAIN = 128`, UDP type 4, TCP frame 0x11
- This end declares `CAP_PLAIN` only when "the user turned on no encryption inside tunnels" **and** the connection really is inside a VPN tunnel. Tunnel detection (`MmNet.tunnelOf`): the peer address is in the tailnet (100.64.0.0/10, fd7a:115c:a1e0::/48),
  or the local address this end uses to connect to it is on a VPN-type adapter (tun / wg / tailscale / zt / EasyTier and so on), or the peer is loopback and the Tailscale plugin is in use (userspace proxy). LAN, hotspot and direct public connections never declare it.
- When both sides declare it, **audio** goes in plaintext: UDP type `U_AUDIO_PLAIN = 4` (same header as type 1, content = the encoded data as is, no tag); TCP outer frame `T_PLAIN_AUDIO = 0x11` (content = the inner M_AUDIO as is, not in SEALED and not using the control counter).
  The handshake (SPAKE2 pairing code authentication), control messages and UDP probes stay encrypted. If either side did not declare it → encrypted as usual. If plaintext audio is received without having declared it → dropped (counted as rejected).
- A plaintext datagram still checks connId and the pn replay window but has no authentication: it should be used only inside a tunnel (the tunnel itself encrypts and authenticates the peer).
