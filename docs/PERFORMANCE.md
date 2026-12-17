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

## Autonomous workload

Run `./gradlew :server:smokeEndurance --offline --console=plain` after dependency setup. Ten empty survival profiles join a new normal world on seed 20261217 with ordinary mob spawning. The probe enables autonomous mode, warms up for 100 ticks, then measures 3,600 ticks. Set `-PolympusSoakSeconds=900` for 15 minutes at 20 TPS. Values are multiples of five from 15 to 86,400. On slow servers actual duration increases.

Every 100 ticks the fixture collects the full preceding tick window and samples real task counts, heap use, loaded chunks, recent pathfinding cost and effective profile. The final `ENDURANCE` line includes wall-clock TPS, tick percentiles, sampled task activity, peak sampled Java heap and mean CPU cores used by the server process. CPU includes startup work that continues into the measured interval. A missing CPU duration is reported as NaN. Goals are finite, so activity can drop as work finishes or agents back off. A passing result establishes identity, survival, task and telemetry checks. Compare the reported timings separately against the target.

On this Mac, the three-minute autonomous run with several other Java builds and servers active measured **19.999 TPS** over 180.011 seconds. Mean 10.86 ms, p95 31.00 ms, p99 72.31 ms, maximum 377.44 ms. Mean process CPU use was 0.38 cores. The 36 samples recorded a peak of 650 MiB used heap, 1,600–1,922 loaded chunks, 6.39 active tasks on average and ten at peak. This measured search and backoff under load. There were 21 failed attempts to reach unclaimed trees, nine searches still running at the stop and zero completed gathering orders. Some ticks exceeded 50 ms. This is not evidence of 24-hour stability or ten productive jobs.

A separate 90-second trial used a normal seed 1 world with the production mod, ten newly spawned players and `olympus group mode autonomous`. The final inventories showed eight planks each for Atlas, Athena, Hades, Artemis, Hermes and Poseidon. Four searches were cancelled when the server stopped. The server reported a 5.8 ms mean, 11.5 ms p95 and 41.6 ms p99 on its last 100 ticks. This spot reading cannot be compared directly with the three-minute distribution.

The controller-linked idle test during concurrent builds recorded 19.998 TPS, mean 9.56 ms, p95 38.64 ms, maximum 85.27 ms and 388 MiB used heap. This illustrates how short samples can vary with host load.

## Performance profiles

A more recent controller-linked idle run with observation enabled recorded 19.999 TPS, 2.71 ms mean, p95 5.67 ms, max 23.72 ms and 213 MiB used Java heap. It used the same flat world protocol. The separate starter test took 2,113 active ticks to place 33 world cells, including the upper half of a door. Completion time alone cannot establish TPS.

`OLYMPUS_PERFORMANCE` selects the starting server budget. `olympus profile eco` changes it live. `OLYMPUS_PROFILE` selects the controller inference budget at launch and is independent.

| Server profile | Map rays per tick | A* expansions per search tick | Ticks between idle decisions |
| --- | ---: | ---: | ---: |
| eco | 2 | 1 | 100 |
| balanced | 10 | 3 | 20 |
| maximum | 16 | 5 | 10 |

The default auto mode starts balanced. Three consecutive 20-tick samples at or above 38 MSPT or 90% used heap trigger eco. Twenty samples below 70% of the time threshold and 75% heap restore balanced. Set `OLYMPUS_TARGET_MSPT` to an integer from 10 to 50 to adjust the threshold. Explicit tasks and essential reflexes keep running. Automatic inference reviews wait during eco. Snapshots report loaded chunks across dimensions, active skills and accumulated A* expansion time in the latest sample.

## Private model measurements for 0.2

Measured on the development Mac on December 17, 2026 with Ollama 0.40.23 on loopback, cloud disabled, balanced controller, two model slots, two requests per model and 4,096 effective tokens per running slot. Model downloads are separate. Elapsed time starts at the server request and ends when the validated answer is delivered. Desktop polling and rendering can add time. The questions were short. These are small samples under concurrent development load.

| Test | Local requests | Median | Slowest |
| --- | ---: | ---: | ---: |
| Both agents on Qwen2.5 1.5B | 11 | 372 ms | 765 ms |
| Atlas Qwen3 0.6B and Athena Qwen2.5 1.5B, first joint run | 11 | 293 ms | 3,012 ms |
| Same two models, later generated-world build | 11 | 349 ms | 694 ms |

On the same generated-world build, two additional private questions during site survey finished in 238 and 387 ms. The first joint run's initial Atlas answer overlapped model loading. Its subsequent eight chat requests took 186–349 ms. Its Athena design took 487 ms. The two model runners reported 1,316,990,484 and 1,358,660,894 bytes of GPU allocation respectively. The native-host run separately observed replies in 395 and 339 ms, a Japanese design in 467 ms and continued follow movement. No paid requests or live subscription authentication were used. The provider monitor and the server use different timing boundaries.

Reproduce with [the conversation test](TESTING.md) and record the model names, local machine, concurrent jobs, prompt selection, provider source and warmup status. Explicitly specified designs can now bypass inference. A fallback is not a successful model request.

### Concurrent replies, Studio and extended trials

The ten-player conversation test assigned five players to each of the two Qwen tags. After warmup, ten short questions sent together returned ten Ollama replies in **891 ms median**, **1,395 ms maximum**, or 1,480 ms total including polling. A subsequent structured design took 496 ms. A repeat with the same two model tags returned all ten replies in **811 ms median** and **1,287 ms maximum**, or 1,389 ms including polling. Two subsequent design requests took 447 ms and 452 ms. These figures include contention between players. They do not predict response times for longer prompts or ten separately loaded models.

The native Design studio test made two sequential warm requests with the tower side, skyline and facade fixed. Atlas on Qwen3 0.6B chose Briar and Meadow in 272 ms. Athena on Qwen2.5 1.5B chose Hearth and Rose in 358 ms. Times include a local model list check and response validation, excluding rendering and export. Both routes were loopback only. A separate 1360 × 880 preview test on the M5 Pro measured 66 animation callback intervals after nine warmups. Median and p90 were 16.7 and 16.8 ms in Chromium, 17 and 18 ms in WebKit. Callback timing is independent of server tick rate.

Two further ten-agent autonomous runs on seed 20261217 used default normal terrain, no models and 100-tick sample windows. The longer trial preceded the later improvements to sharing tree locations.

| Ticks | Seconds | TPS | Mean / p95 / p99 ms | Max ms | Mean / peak busy | Peak MiB | Mean CPU cores |
| ---: | ---: | ---: | --- | ---: | --- | ---: | ---: |
| 24,000 | 1,200.684 | 19.989 | 6.18 / 12.81 / 38.88 | 553.28 | 1.13 / 10 | 769 | 0.173 |
| 6,000 | 299.994 | 20.000 | 6.88 / 15.40 / 44.78 | 191.50 | 7.55 / 10 | 697 | 0.250 |

The long trial had 30 unsuccessful wood orders and considerable idle time. The later run observed Artemis gathering three logs and crafting boards. Other scouts had partial pickups. These are different workloads. A 20-minute trial does not validate overnight use, sustained construction or Windows gaming load.
