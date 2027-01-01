# Diagnosing startup after an Android reboot

## What can run concurrently

The server queues the system user's manager handoff first. Before enumerating
packages for that user, it probes up to 12 package names from saved grants.
For a running client, the server checks the current grant, package identity,
user UID and API declaration before attempting delivery. A process or UID
event during discovery can consume a pending hint once. The hint alone
cannot authorize attachment.

The discovery worker waits up to 250 ms for the submitted early deliveries.
This budget excludes the initial process probes. Expiry lets discovery
continue while outstanding calls finish. Provider calls run in order for
each UID and can overlap across UIDs. The first bulk scan still runs, even
when all early calls succeed. Secondary users share a separate queue so a
slow profile scan does not block the system user's unlock refresh.

A process can start after the listing was read but before it is published.
Once the list is ready, the worker rechecks each UID observed during
discovery against live process state, after any delivery from that list.

If a listing fails, the worker retries after 1, 2 and 4 seconds before
falling back to individual checks. At that point the worker does the same
recheck for that user. A terminal using `rish` can
also verify its package and UID when attaching without declaring `API_V23`.
Attachment alone grants no permission. An unlock during a locked or uncertain
listing requires a fresh scan. Package ownership must still be checked when
using saved decisions. The same package in two users has distinct UIDs and
must have distinct user service records.

## Reading the timeline

An automatic ADB request can race a host command outside the manager's
process. The shell starter takes a nonblocking advisory lock on its own
executable during launch. Only automatic requests use `--join-if-busy` and
wait for the other starter's Binder on contention. After 10 seconds without
a live Binder the manager can retry once if the request is still current.
Explicit restarts and devices without lock support keep the usual behavior.
Root and system starts do not participate.

Use the manager's starter log and compare uptime values from the same
boot. Match the server PID and user ID before comparing phases. Repeated
boots can reuse a PID. Some detailed markers are build dependent.

The starter and server try the manager's external files directory first
and fall back to its media directory. Each line in `starter.log` carries
the same `[start-time-in-ms-starter-pid]` prefix for one attempt. On ADB
starts the parent writes its buffered transcript after the fork. Include
matching server lines before the divider and in `starter.log.1` if the
log rotated. Use uptime within a boot for timing, since wall time can change.

| Marker | What it establishes |
| --- | --- |
| `main entered` | ART reached the server entry point. Native startup and process creation precede it. |
| `service created, entering the main looper` | The server constructor returned. Discovery may already be running. |
| `manager delivery` | The result of that user's manager handoff. |
| `listing packages` and `listed` | Time spent obtaining a user's package list. |
| `attachApplication from` | A request arrived. Check the client callback or a successful call to confirm it worked. |
| `handed the binder to the clients` | The batch finished its attempts. Individual deliveries may have failed. |

Measure the client receiving its Binder and connecting to its first user
service separately. A slow provider can finish after the next profile starts.
Neither event proves that the client has drawn its UI.

## Regression checks

Initialize the pinned API submodule before building. Run
`./gradlew :server:testDebugUnitTest :manager:testDebugUnitTest` for the
startup gates, delivery ordering and log selection tests. Check a minified
manager build as well, including a cold
start after unlock that exercises Room and WorkManager.

On a test device, record the Android version, startup method, user layout,
lock state and build. Repeat cold boots with a saved grant and with no
eligible early client. Check an already running client, a client starting
during enumeration and a client starting after unlock. Verify the manager
handoff and a working user service for each applicable user. Confirm that
denied or reassigned packages do not gain access. Exercise both locked and
already unlocked starts where available.
