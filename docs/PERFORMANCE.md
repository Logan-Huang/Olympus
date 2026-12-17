# Performance

Current target for a warmed server is 20 TPS with p95 below the 50 ms tick budget. A short idle sample only establishes feasibility for the next milestone.

## Measurements on December 17, 2026

macOS 26.4.1 arm64, 24 GB unified memory, 18 logical CPUs, Temurin 25.0.5, 2 GiB Java heap limit, Minecraft 26.4, view distance 6, simulation distance 5. Ten simulated players near spawn, no human clients, no inference.

| Workload | Tick rate | Mean MSPT | p95 MSPT | Additional evidence |
| --- | ---: | ---: | ---: | --- |
| Automated flat world, mobs disabled, idle | 19.995 | 2.35 | 4.10 | 5.42 ms max, 243 MiB used Java heap at sample end |
| Automated flat world, repeat with Gradle dependencies offline | 19.987 | 2.32 | 3.64 | 6.94 ms max, 232 MiB used Java heap at sample end |
| Normal generated development world, idle | 20 target | 5.6 | 10.0 | Vanilla tick query, p50 5.5 ms, p99 18.9 ms |

The automated run warms up for 60 ticks and divides 200 ticks by monotonic elapsed time (10.0026 and 10.0066 seconds). Tick durations come from the server's last 100 samples. Used heap is a point reading before any forced collection. In the normal world, the console queried a 100-tick sample roughly 15 seconds after the last join. Only the automated row measures elapsed TPS. One earlier run with a single player shortly after initial terrain generation had p99 222.3 ms. Minecraft Services timeouts also coincided with startup delays in some runs. Excluding startup hides those stalls, so track them separately.

Reproduce with `./gradlew :server:smokeTest --console=plain`. Record the `BENCH` line, startup logs and deviations. Repeat with an empty baseline, one and ten players, varied terrain, actual work, human clients, then local inference. Keep hardware, distance, seed, JVM, mod versions and warm-up fixed when comparing changes. Record wall TPS, tick latency distribution, CPU, heap and process memory, chunks, planning time, queue depth, active skills, inference latency and GPU/VRAM where available. Reassess under gaming load on Windows and during multi-hour and 24-hour soaks. No conclusions yet about those workloads.

## With the local controller

A later loopback run with ten idle agents, reactions enabled and the deterministic controller connected measured 19.996 TPS over 200 ticks. The last 100 ticks averaged 2.58 ms with p95 of 4.14 ms, max 30.74 ms and a heap reading of 218 MiB. In the second process one agent completed the four-log survival scenario in 769 ticks, including the cancelled mining attempt. This sample predates the additional protection and roof-height checks. It measures one scripted workload on flat ground. It cannot establish throughput for ten active builders or a local model.
