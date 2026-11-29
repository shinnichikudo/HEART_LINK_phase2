# Chat idle-load comparison: polling and SSE

The numbers below are a code-path estimate, not a live throughput benchmark. They count repository calls in `ChatService` and `ChatController`; they do not claim SQL duration, latency, or server capacity.

## Calls per idle client

A history polling request runs three repository methods: check that the user exists, load and authorize the match, and fetch one message page. This still runs when no new message exists.

An SSE connection runs the user and match checks once when it opens. While it stays idle, SSE heartbeats are sent from memory every 15 seconds and do not call a repository. Sending a real message still performs the normal database writes in either design; this comparison concerns idle clients waiting for messages.

For `N` clients, observation time `T` seconds, and polling interval `P` seconds:

- Polling repository calls: `3 × N × ceil(T / P)`
- SSE repository calls while idle: `2 × N`

Example: 20 clients waiting for 60 seconds, polling every 2 seconds:

- Polling: `3 × 20 × 30 = 1,800` repository calls
- SSE: `2 × 20 = 40` repository calls to establish the streams, then zero for idle heartbeats
- Estimated idle repository-call reduction: `45×` in this scenario

Polling makes a new message wait until the next poll (up to the polling interval, averaging about half that interval for evenly timed arrivals). SSE sends the event after the message transaction commits, subject to network and server scheduling.

## Run the HTTP load harness

The standard-library script in `benchmark/chat_polling_sse.py` records actual client-side request counts, HTTP statuses, response/connection latency percentiles, and SSE `message.created` events. Create a local credentials file with one line per client, formatted as `<access_token> <match_id>`. Each token must belong to an active match. Keep this file out of Git.

Run the two modes against the same test deployment and comparable client data:

```powershell
python benchmark/chat_polling_sse.py --base-url http://localhost:8080 --credentials-file benchmark/chat-clients.txt --mode polling --seconds 60 --poll-interval 2
python benchmark/chat_polling_sse.py --base-url http://localhost:8080 --credentials-file benchmark/chat-clients.txt --mode sse --seconds 60
```

Use different accounts or a fresh application process for each run so per-user limits from the first run do not affect the second. While the SSE run is active, send test messages from a separate client to observe event delivery. The script measures client traffic and latency; use Hibernate statistics or a datasource proxy to measure actual SQL count and query time.

The estimate assumes one application instance. SSE connections and rate-limit buckets currently live in that instance's memory; a multi-instance deployment needs shared pub/sub and shared rate-limit state.