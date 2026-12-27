// SPDX-License-Identifier: GPL-3.0-or-later

// The host's part of each frame, timed against the panel's refresh for Android's performance
// hints (APerformanceHint, API 33–37).
//
// A frame of the compositor's crosses this process in stages: its command buffers, which the
// library takes from the guest, turns into Vulkan work and submits; their completion, which
// the guest's swap waits for; and the swap's present, whose surface the window draws. Each stage
// is short, and each runs on a thread of this process that wakes for it, on a CPU the kernel's
// governor keeps slow while each thread's load looks light. The compositor draws into two
// surfaces, and starts a frame only once the frame two before is off its surface: where the
// stages add up to more than a refresh, the next frame starts a refresh late.
//
// So this process keeps one hint session of its threads, the way a game's renderer does, and
// reports for each present the window drew how long the frame took from the compositor's swap
// (ikernel's SwapEnd) to the window's picture of it, plus accumulated GPU command-buffer time
// via API 35+ APerformanceHint_reportActualWorkDuration2 (falling back to CPU duration alone
// via reportActualWorkDuration on older Android). The target is three quarters of the refresh
// period. After an idle gap the first report requests extra headroom (and notifies API 36+
// PowerHAL of CPU/GPU workload increases via notifyWorkloadIncrease); sudden single-frame
// spikes after on-target frames emit rate-limited notifyWorkloadSpike hints. A Pixel 11 Pro
// (PowerVR CXTP-48-1536) dragging its Home Screen at 120 Hz showed 83 to 93 frames a second
// with no session (--no-frame-hint) and 100 to 109 with one over this process's threads
// (**measured** 2026-12-11, docs/gpu/powervr.md); one over a single stage's threads did little,
// one of no thread of this process's (the GPU's headroom alone) nothing, and one over the
// compositor's threads in the guest no more than this one.
//
// Try every thread first as an ordinary session (up to 32 threads), keeping full multi-stage
// coverage where the device allows it. On devices that refuse the full set (e.g. 47 threads
// on OnePlus CPH2651) and advertise a smaller graphics pipeline limit, fall back to a
// GRAPHICS_PIPELINE session via ASessionCreationConfig / createSessionUsingConfig (shrinking on
// EBUSY) or an ordinary session of that count, then halve down to one. Prefer the thread
// reporting the frame, then the window and core translation/display threads (`reims-vgpu.wind`,
// `m2v-submit`, `m2v-complete`, `gpu-service`, `display-link`), then frame-critical vGPU threads
// (`rvg-control`, `rvg-refresh`, `rvg-ring0-*`, `rvg-queue-*`, `rvg-lane-*`, `rvg-helper*`,
// `rvg-surfaces-*`), then the host's own threads, then the library's background workers
// (its shader compile pool, age timers, and async scanner): under a tight cap neither
// early-TID vGPU threads nor workers displace core frame threads.
//
// Never hand over more than 32 ids, however many threads there are: a refusal is recoverable,
// but one vendor's powerhal copies the ids into a 128-byte field (32 ids) without checking the
// count first, and a session of 45 overflowed it into a host kernel panic (#983). Over 32 the
// preferred order is tried truncated, and a refusal still falls back as below.
//
// Guest processes come and go with their threads. After the initial scan, refresh off the
// present path via an async /proc scanner at most once every two seconds and retry only when
// the full set changes, including after a refusal. API 34+ updates a live session with
// setThreads; API 33 creates a new session.
#pragma once
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>
#include <utility>
#include <vector>

class FrameHint {
  using GetManager = void* (*)();
  using CreateSession = void* (*)(void* manager, const int32_t* tids, size_t size, int64_t target_ns);
  using UpdateTarget = int (*)(void* session, int64_t target_ns);
  using ReportActual = int (*)(void* session, int64_t actual_ns);
  using CloseSession = void (*)(void* session);
  using SetThreads = int (*)(void* session, const pid_t* tids, size_t size);
  using MaxThreads = int (*)(void* manager);
  using NotifyWorkload = int (*)(void* session, bool cpu, bool gpu, const char* debug_name);
  using GetPreferredRate = int64_t (*)(void* manager);
  using IsFeatureSupported = bool (*)(int32_t feature);
  using ConfigCreate = void* (*)();
  using ConfigRelease = void (*)(void* config);
  using ConfigSetTids = void (*)(void* config, const pid_t* tids, size_t size);
  using ConfigSetTarget = void (*)(void* config, int64_t target_ns);
  using ConfigSetBool = void (*)(void* config, bool enabled);
  using CreateSessionUsingConfig = int (*)(void* manager, void* config, void** session_out);
  using WorkDurationCreate = void* (*)();
  using WorkDurationRelease = void (*)(void* work_duration);
  using WorkDurationSetNs = void (*)(void* work_duration, int64_t value_ns);
  using ReportActual2 = int (*)(void* session, void* work_duration);

 public:
  // APerformanceHintFeature enum values from AOSP android/performance_hint.h.
  static constexpr int32_t kFeatureSessions = 0;
  static constexpr int32_t kFeatureGraphicsPipeline = 3;

  // What a thread is, for the fallback ranking: the window that draws the frame, a core
  // translation/display thread, a frame-critical vGPU control/queue/lane/surface/helper thread,
  // the host's other threads, and the library's background workers.
  enum class ThreadKind { kWindow, kFrame, kVgpu, kHost, kLibrary };

  // Accept numbered workers and the unnumbered names proposed in #1802.
  static ThreadKind classify_comm(const char* comm) {
    const auto matches_worker = [comm](const char* prefix, size_t length) {
      return strncmp(comm, prefix, length) == 0 &&
             (comm[length] == '-' || comm[length] == '\n' || comm[length] == '\0');
    };
    if (strncmp(comm, "reims-vgpu.wind", 15) == 0) return ThreadKind::kWindow;
    if (strncmp(comm, "m2v-submit", 10) == 0 || strncmp(comm, "m2v-complete", 12) == 0 ||
        strncmp(comm, "gpu-service", 11) == 0 || strncmp(comm, "display-link", 12) == 0)
      return ThreadKind::kFrame;
    if (strncmp(comm, "rvg-control", 11) == 0 || strncmp(comm, "rvg-refresh", 11) == 0 ||
        strncmp(comm, "rvg-ring0-", 10) == 0 || matches_worker("rvg-queue", 9) ||
        matches_worker("rvg-lane", 8) || matches_worker("rvg-helper", 10) ||
        strncmp(comm, "rvg-surfaces-", 13) == 0)
      return ThreadKind::kVgpu;
    if (strncmp(comm, "reims-vgpu", 10) == 0 || strncmp(comm, "rvg-", 4) == 0 ||
        strncmp(comm, "frame-hint-scan", 15) == 0 || strncmp(comm, "gpu-reclaim", 11) == 0 ||
        strncmp(comm, "gpu-perf-scan", 13) == 0)
      return ThreadKind::kLibrary;
    return ThreadKind::kHost;
  }

  static bool is_compile_thread(const char* comm) {
    return strncmp(comm, "rvg-compile", 11) == 0;
  }

  // The hint service's functions, this process's threads and clock, and what each of those
  // threads is: the platform's below, a test's where it gives them.
  struct Seams {
    std::vector<int32_t> (*threads)() = nullptr;
    int64_t (*now)() = nullptr;
    int32_t (*self)() = nullptr;
    ThreadKind (*thread_kind)(int32_t tid) = nullptr;
    CreateSession create = nullptr;
    UpdateTarget update_target = nullptr;
    ReportActual report = nullptr;
    CloseSession close = nullptr;
    SetThreads set_threads = nullptr;
    MaxThreads max_threads = nullptr;
    NotifyWorkload notify_workload_increase = nullptr;
    GetPreferredRate preferred_rate = nullptr;
    IsFeatureSupported is_feature_supported = nullptr;
    ConfigCreate config_create = nullptr;
    ConfigRelease config_release = nullptr;
    ConfigSetTids config_set_tids = nullptr;
    ConfigSetTarget config_set_target = nullptr;
    ConfigSetBool config_set_graphics_pipeline = nullptr;
    CreateSessionUsingConfig create_using_config = nullptr;
    WorkDurationCreate work_create = nullptr;
    WorkDurationRelease work_release = nullptr;
    WorkDurationSetNs work_set_start = nullptr;
    WorkDurationSetNs work_set_total = nullptr;
    WorkDurationSetNs work_set_cpu = nullptr;
    WorkDurationSetNs work_set_gpu = nullptr;
    ReportActual2 report2 = nullptr;
    NotifyWorkload notify_workload_spike = nullptr;
    bool async_scan = false;
  };

  // `say` writes a line of the host's log.
  explicit FrameHint(void (*say)(const char* fmt, ...)) : say_(say) {
    seams_.async_scan = true;
    defaults();
  }

  // A test's: the service and the process as `seams` gives them, with `manager` its own.
  FrameHint(void (*say)(const char* fmt, ...), const Seams& seams, void* manager)
      : say_(say), seams_(seams), manager_(manager) {
    defaults();
    loaded_ = true;
  }

  ~FrameHint() {
    if (scan_thread_.joinable()) {
      {
        std::lock_guard<std::mutex> hold(scan_lock_);
        scan_stop_ = true;
        scan_cv_.notify_all();
      }
      scan_thread_.join();
    }
    if (work_duration_ && seams_.work_release) {
      seams_.work_release(work_duration_);
      work_duration_ = nullptr;
    }
    if (session_ && seams_.close) {
      seams_.close(session_);
      session_ = nullptr;
    }
  }

  // Wait until any queued async scan has completed (for deterministic tests).
  void wait_for_scan_idle() {
    for (;;) {
      std::unique_lock<std::mutex> hold(scan_lock_);
      if (!scan_pending_ && !scan_running_) return;
      scan_cv_.wait(hold, [this] { return !scan_pending_ && !scan_running_; });
    }
  }

  // A frame the window drew (or timed out waiting for), `actual_ns` after the compositor's swap,
  // against a refresh of `period_ns` (and optional `gpu_ns` for split CPU/GPU ADPF reporting).
  // Nothing for a time of none, or a frame that took a second or more (a guest that stood still,
  // not a frame). Timed-out presents still reach ADPF; only confirmed draws enter the swap-to-picture
  // summary.
  void report(int64_t actual_ns, int64_t period_ns, int64_t gpu_ns = 0, bool drawn = true) {
    if (actual_ns <= 0 || period_ns <= 0 || actual_ns >= kSecondNs) return;
    gpu_ns = (gpu_ns > 0 && gpu_ns < kSecondNs) ? gpu_ns : 0;
    std::vector<std::string> logs;
    bool wake_scanner = false;
    {
      std::lock_guard<std::mutex> hold(lock_);
      if (unsupported_ || !load(&logs)) {
        // Print any one-time load failure logs below outside lock_.
      } else {
        const int64_t now = seams_.now();
        reporter_tid_ = seams_.self();
        if (threads_at_ < 0) {
          if (seams_.preferred_rate && manager_ && seams_.preferred_rate(manager_) < 0) {
            unsupported_ = true;
            logs.emplace_back("the frame hint: power HAL reports no hint session support");
          } else {
            update_threads(now, &logs);
          }
        } else if (now - threads_at_ >= kThreadRefreshNs) {
          if (seams_.async_scan) {
            threads_at_ = now;
            wake_scanner = true;
          } else {
            update_threads(now, &logs);
          }
        }
        if (session_ && !unsupported_) {
          const int64_t effective_target = (period_ns * 3) / 4;
          if (effective_target != target_ns_ && seams_.update_target(session_, effective_target) == 0)
            target_ns_ = effective_target;
          int64_t reported_ns = actual_ns;
          const bool idle_resume = last_report_at_ >= 0 && now - last_report_at_ > kIdleGapNs;
          if (idle_resume) {
            reported_ns = std::max(actual_ns, effective_target * 2);
            if (seams_.notify_workload_increase)
              seams_.notify_workload_increase(session_, true, true, "idroid-resume");
          } else if (seams_.notify_workload_spike && last_actual_ns_ >= 0 &&
                     last_actual_ns_ <= effective_target &&
                     (actual_ns > effective_target * 2 || gpu_ns > effective_target * 2) &&
                     (last_spike_at_ < 0 || now - last_spike_at_ >= kSpikeCooldownNs)) {
            seams_.notify_workload_spike(session_, actual_ns > effective_target * 2,
                                         gpu_ns > effective_target * 2, "idroid-spike");
            last_spike_at_ = now;
          }
          if (launch_floor_until_ > 0) {
            if (now >= launch_floor_until_) {
              launch_floor_until_ = 0;
            } else {
              reported_ns = std::max(reported_ns, effective_target * 2);
            }
          }
          last_report_at_ = now;
          last_actual_ns_ = actual_ns;
          report_work_locked(now, reported_ns, gpu_ns);
          note(now, actual_ns, drawn, &logs);
        }
      }
    }
    if (wake_scanner) trigger_async_scan();
    for (const std::string& line : logs) say_("%s", line.c_str());
  }

  // Requests immediate ADPF CPU/GPU headroom when a foreground iOS app starts cold,
  // before the next compositor frame or during a static splash screen.
  void notify_launch() {
    std::lock_guard<std::mutex> hold(lock_);
    if (unsupported_ || threads_at_ < 0 || !session_) return;
    const int64_t now = seams_.now();
    if (last_launch_boost_at_ >= 0 && now >= last_launch_boost_at_ &&
        now - last_launch_boost_at_ < kLaunchBoostCooldownNs)
      return;
    last_launch_boost_at_ = now;
    launch_floor_until_ = now + kLaunchFloorNs;
    const int64_t boost_target = target_ns_ ? target_ns_ : kSecondNs / 60;
    if (seams_.notify_workload_increase)
      seams_.notify_workload_increase(session_, true, true, "idroid-launch");
    report_work_locked(now, boost_target * 2, 0);
  }

 private:
  static constexpr int64_t kSecondNs = 1000000000;
  static constexpr int64_t kThreadRefreshNs = 2 * kSecondNs;
  static constexpr int64_t kIdleGapNs = 250000000;
  static constexpr int64_t kSpikeCooldownNs = 500000000;
  static constexpr int64_t kLaunchBoostCooldownNs = 100000000;
  static constexpr int64_t kLaunchFloorNs = 100000000;
  static constexpr size_t kTimes = 256;  // the frames of a second the summary's median is of
  // The most ids a session is ever handed (see the header): a vendor field of 128 bytes.
  static constexpr size_t kMaxSessionThreads = 32;

  // What a test leaves out: the platform's own.
  void defaults() {
    if (!seams_.threads) seams_.threads = &FrameHint::process_threads;
    if (!seams_.now) seams_.now = &FrameHint::now_ns;
    if (!seams_.self) seams_.self = &FrameHint::self_tid;
    if (!seams_.thread_kind) seams_.thread_kind = &FrameHint::thread_kind;
  }

  static int64_t now_ns() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return static_cast<int64_t>(ts.tv_sec) * kSecondNs + ts.tv_nsec;
  }

  static int32_t self_tid() { return static_cast<int32_t>(syscall(SYS_gettid)); }

  static bool thread_comm(int32_t tid, char (&comm)[64]) {
    char path[48];
    snprintf(path, sizeof path, "/proc/self/task/%d/comm", tid);
    const int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    const ssize_t n = read(fd, comm, sizeof comm - 1);
    close(fd);
    return n > 0;
  }

  // What `tid` is, from one comm read: `reims-vgpu.wind` draws the window; the translator's
  // submit and completion threads and this host's service and display threads carry the frame;
  // `reims-vgpu.graphics-*` control, refresh, ring0, queue, lane, helper, and surface threads
  // (shortened on Linux to `rvg-*` inside `thread_times.rs`) form their own tier below core frame
  // threads so early TIDs cannot evict them on capped devices; the rest of the library's `rvg-*` /
  // `reims-vgpu*` threads are background workers.
  static ThreadKind thread_kind(int32_t tid) {
    char comm[64] = {};
    if (!thread_comm(tid, comm)) return ThreadKind::kHost;
    return classify_comm(comm);
  }

  // Whether the hint service's functions and manager are here: looked up once (lock_ held).
  bool load(std::vector<std::string>* logs) {
    if (loaded_) return manager_ != nullptr && !unsupported_;
    loaded_ = true;
    void* lib = dlopen("libandroid.so", RTLD_NOW);
    if (!lib) return false;
    auto get_manager = reinterpret_cast<GetManager>(dlsym(lib, "APerformanceHint_getManager"));
    seams_.create = reinterpret_cast<CreateSession>(dlsym(lib, "APerformanceHint_createSession"));
    seams_.update_target = reinterpret_cast<UpdateTarget>(dlsym(lib, "APerformanceHint_updateTargetWorkDuration"));
    seams_.report = reinterpret_cast<ReportActual>(dlsym(lib, "APerformanceHint_reportActualWorkDuration"));
    seams_.close = reinterpret_cast<CloseSession>(dlsym(lib, "APerformanceHint_closeSession"));
    seams_.set_threads = reinterpret_cast<SetThreads>(dlsym(lib, "APerformanceHint_setThreads"));
    seams_.preferred_rate =
        reinterpret_cast<GetPreferredRate>(dlsym(lib, "APerformanceHint_getPreferredUpdateRateNanos"));
    // Introduced in API 35/36.
    seams_.is_feature_supported =
        reinterpret_cast<IsFeatureSupported>(dlsym(lib, "APerformanceHint_isFeatureSupported"));
    seams_.max_threads =
        reinterpret_cast<MaxThreads>(dlsym(lib, "APerformanceHint_getMaxGraphicsPipelineThreadsCount"));
    seams_.notify_workload_increase = reinterpret_cast<NotifyWorkload>(
        dlsym(lib, "APerformanceHint_notifyWorkloadIncrease"));
    seams_.notify_workload_spike =
        reinterpret_cast<NotifyWorkload>(dlsym(lib, "APerformanceHint_notifyWorkloadSpike"));
    seams_.config_create = reinterpret_cast<ConfigCreate>(dlsym(lib, "ASessionCreationConfig_create"));
    seams_.config_release = reinterpret_cast<ConfigRelease>(dlsym(lib, "ASessionCreationConfig_release"));
    seams_.config_set_tids = reinterpret_cast<ConfigSetTids>(dlsym(lib, "ASessionCreationConfig_setTids"));
    seams_.config_set_target =
        reinterpret_cast<ConfigSetTarget>(dlsym(lib, "ASessionCreationConfig_setTargetWorkDurationNanos"));
    seams_.config_set_graphics_pipeline =
        reinterpret_cast<ConfigSetBool>(dlsym(lib, "ASessionCreationConfig_setGraphicsPipeline"));
    seams_.create_using_config =
        reinterpret_cast<CreateSessionUsingConfig>(dlsym(lib, "APerformanceHint_createSessionUsingConfig"));
    seams_.work_create = reinterpret_cast<WorkDurationCreate>(dlsym(lib, "AWorkDuration_create"));
    seams_.work_release = reinterpret_cast<WorkDurationRelease>(dlsym(lib, "AWorkDuration_release"));
    seams_.work_set_start =
        reinterpret_cast<WorkDurationSetNs>(dlsym(lib, "AWorkDuration_setWorkPeriodStartTimestampNanos"));
    seams_.work_set_total =
        reinterpret_cast<WorkDurationSetNs>(dlsym(lib, "AWorkDuration_setActualTotalDurationNanos"));
    seams_.work_set_cpu =
        reinterpret_cast<WorkDurationSetNs>(dlsym(lib, "AWorkDuration_setActualCpuDurationNanos"));
    seams_.work_set_gpu =
        reinterpret_cast<WorkDurationSetNs>(dlsym(lib, "AWorkDuration_setActualGpuDurationNanos"));
    seams_.report2 = reinterpret_cast<ReportActual2>(dlsym(lib, "APerformanceHint_reportActualWorkDuration2"));
    if (!get_manager || !seams_.create || !seams_.update_target || !seams_.report || !seams_.close) {
      logs->emplace_back("the frame hint: this Android has no performance hints");
      unsupported_ = true;
      return false;
    }
    if (seams_.is_feature_supported && !seams_.is_feature_supported(kFeatureSessions)) {
      logs->emplace_back("the frame hint: performance hint sessions unsupported");
      unsupported_ = true;
      return false;
    }
    manager_ = get_manager();
    if (!manager_) {
      logs->emplace_back("the frame hint: no performance hint manager");
      return false;
    }
    if (seams_.preferred_rate && seams_.preferred_rate(manager_) < 0) {
      unsupported_ = true;
      logs->emplace_back("the frame hint: power HAL reports no hint session support");
      return false;
    }
    return true;
  }

  // An optional fallback size for a refused session.
  size_t platform_limit() {
    if (!seams_.max_threads || !manager_) return 0;
    const int max = seams_.max_threads(manager_);
    return max > 0 ? static_cast<size_t>(max) : 0;
  }

  // This process's threads, in order.
  static std::vector<int32_t> process_threads() {
    std::vector<int32_t> tids;
    DIR* dir = opendir("/proc/self/task");
    if (!dir) return tids;
    while (dirent* e = readdir(dir))
      if (e->d_name[0] >= '0' && e->d_name[0] <= '9') tids.push_back(atoi(e->d_name));
    closedir(dir);
    std::sort(tids.begin(), tids.end());
    return tids;
  }

  // Rank threads: the thread reporting the frame, the window thread that draws it, the core
  // translation/display threads, the frame-critical vGPU threads, the host's other threads, then
  // the library's background workers. Within each group keep current members ahead of new
  // arrivals, so a new thread of a tier can replace a lower tier without displacing a peer.
  std::vector<int32_t> preferred_locked(const std::vector<std::pair<int32_t, ThreadKind>>* kinds,
                                        int32_t self) const {
    std::vector<int32_t> held_window, fresh_window, held_frame, fresh_frame, held_vgpu,
        fresh_vgpu, held_host, fresh_host, held_library, fresh_library;
    std::vector<int32_t> chosen;
    chosen.reserve(all_.size());
    for (size_t i = 0; i < all_.size(); ++i) {
      const int32_t tid = all_[i];
      if (tid == self) {
        chosen.push_back(tid);
        continue;
      }
      const bool held = std::binary_search(tids_.begin(), tids_.end(), tid);
      const ThreadKind kind =
          (kinds && i < kinds->size() && (*kinds)[i].first == tid)
              ? (*kinds)[i].second
              : seams_.thread_kind(tid);
      std::vector<int32_t>* list = nullptr;
      switch (kind) {
        case ThreadKind::kWindow:
          list = held ? &held_window : &fresh_window;
          break;
        case ThreadKind::kFrame:
          list = held ? &held_frame : &fresh_frame;
          break;
        case ThreadKind::kVgpu:
          list = held ? &held_vgpu : &fresh_vgpu;
          break;
        case ThreadKind::kLibrary:
          list = held ? &held_library : &fresh_library;
          break;
        case ThreadKind::kHost:
          list = held ? &held_host : &fresh_host;
          break;
      }
      list->push_back(tid);
    }
    for (const auto* list : {&held_window, &fresh_window, &held_frame, &fresh_frame, &held_vgpu,
                             &fresh_vgpu, &held_host, &fresh_host, &held_library, &fresh_library})
      chosen.insert(chosen.end(), list->begin(), list->end());
    return chosen;
  }

  void report_work_locked(int64_t now, int64_t reported_ns, int64_t gpu_ns) {
    if (gpu_ns > 0 && seams_.report2 && seams_.work_create && seams_.work_release &&
        seams_.work_set_start && seams_.work_set_total && seams_.work_set_cpu &&
        seams_.work_set_gpu) {
      if (!work_duration_) work_duration_ = seams_.work_create();
      if (work_duration_) {
        const int64_t total_ns = std::max(reported_ns, gpu_ns);
        const int64_t start_ns = now > total_ns ? now - total_ns : 1;
        seams_.work_set_start(work_duration_, start_ns);
        seams_.work_set_total(work_duration_, total_ns);
        seams_.work_set_cpu(work_duration_, reported_ns);
        seams_.work_set_gpu(work_duration_, gpu_ns);
        if (seams_.report2(session_, work_duration_) == 0) return;
      }
    }
    seams_.report(session_, reported_ns);
  }

  bool can_create_graphics_config() const {
    return seams_.create_using_config && seams_.config_create && seams_.config_release &&
           seams_.config_set_tids && seams_.config_set_target && seams_.config_set_graphics_pipeline &&
           (!seams_.is_feature_supported || seams_.is_feature_supported(kFeatureGraphicsPipeline));
  }

  // Attempts to create a GRAPHICS_PIPELINE session of up to `max_count` threads, shrinking on EBUSY (lock_ held).
  bool try_create_graphics_pipeline(const std::vector<int32_t>& ranked, size_t max_count,
                                    std::vector<std::string>* logs) {
    if (!can_create_graphics_config()) return false;
    size_t count = std::min({ranked.size(), max_count, kMaxSessionThreads});
    while (count > 0) {
      void* cfg = seams_.config_create();
      if (!cfg) return false;
      seams_.config_set_tids(cfg, ranked.data(), count);
      seams_.config_set_target(cfg, target_ns_ ? target_ns_ : kSecondNs / 60);
      seams_.config_set_graphics_pipeline(cfg, true);
      void* s = nullptr;
      const int rc = seams_.create_using_config(manager_, cfg, &s);
      seams_.config_release(cfg);
      if (rc == 0 && s) {
        session_ = s;
        graphics_pipeline_ = true;
        graphics_cap_ = count;
        tids_.assign(ranked.begin(), ranked.begin() + count);
        std::sort(tids_.begin(), tids_.end());
        refused_ = false;
        if (count < ranked.size()) {
          char msg[160];
          snprintf(msg, sizeof msg, "the frame hint: the session takes %zu of the %zu threads", count,
                   ranked.size());
          logs->emplace_back(msg);
        }
        return true;
      }
      if (s && seams_.close) seams_.close(s);
      if (rc != EBUSY) return false;
      --count;
    }
    return false;
  }

  // A refused setThreads leaves the previous session in place (lock_ held).
  bool try_threads(const std::vector<int32_t>& want, size_t count,
                   std::vector<std::string>* logs) {
    if (session_) {
      if (seams_.set_threads(session_, want.data(), count) != 0) return false;
    } else {
      session_ = seams_.create(manager_, want.data(), count, target_ns_ ? target_ns_ : kSecondNs / 60);
      if (!session_) return false;
      graphics_pipeline_ = false;
      graphics_cap_ = 0;
    }
    tids_.assign(want.begin(), want.begin() + count);
    std::sort(tids_.begin(), tids_.end());
    refused_ = false;
    if (count < want.size()) {
      char msg[160];
      snprintf(msg, sizeof msg, "the frame hint: the session takes %zu of the %zu threads", count,
               want.size());
      logs->emplace_back(msg);
    }
    return true;
  }

  void apply_threads_locked(std::vector<int32_t> all,
                            const std::vector<std::pair<int32_t, ThreadKind>>* kinds,
                            int32_t reporter, std::vector<std::string>* logs) {
    if (all.empty() || all == all_) return;
    all_ = std::move(all);
    if (session_ && all_ == tids_) return;

    std::vector<int32_t> ranked;
    if (session_ && graphics_pipeline_) {
      ranked = preferred_locked(kinds, reporter);
      const size_t n = std::min({ranked.size(), graphics_cap_, kMaxSessionThreads});
      std::vector<int32_t> target(ranked.begin(), ranked.begin() + n);
      std::sort(target.begin(), target.end());
      if (target == tids_) return;
      if (seams_.set_threads && try_threads(ranked, n, logs)) return;
      seams_.close(session_);
      session_ = nullptr;
      graphics_pipeline_ = false;
      graphics_cap_ = 0;
    }

    if (session_ && !seams_.set_threads) {
      seams_.close(session_);
      session_ = nullptr;
    }

    size_t n = all_.size();
    if (n > kMaxSessionThreads) {
      if (ranked.empty()) ranked = preferred_locked(kinds, reporter);
      n = kMaxSessionThreads;
      if (try_threads(ranked, n, logs)) return;
    } else if (try_threads(all_, n, logs)) {
      return;
    }
    const size_t first = n;  // the largest count actually handed over, for the refusal line
    if (n > 1) {
      if (ranked.empty()) ranked = preferred_locked(kinds, reporter);
      const size_t cap = platform_limit();
      bool gp_tried = false;
      while (n > 1) {
        n = cap && cap < n ? cap : (n + 1) / 2;
        if (!session_ && !gp_tried && can_create_graphics_config() && cap > 0 && n <= cap) {
          gp_tried = true;
          if (try_create_graphics_pipeline(ranked, n, logs)) return;
        }
        if (try_threads(ranked, n, logs)) return;
      }
    }
    if (!session_) {
      tids_.clear();
      if (seams_.preferred_rate && manager_ && seams_.preferred_rate(manager_) < 0) {
        unsupported_ = true;
        logs->emplace_back("the frame hint: power HAL reports no hint session support");
        return;
      }
    }
    refused(first, logs);
  }

  void update_threads(int64_t now, std::vector<std::string>* logs) {
    threads_at_ = now;
    auto all = seams_.threads();
    apply_threads_locked(std::move(all), nullptr, reporter_tid_, logs);
  }

  void trigger_async_scan() {
    std::lock_guard<std::mutex> hold(scan_lock_);
    if (scan_stop_) return;
    if (!scan_thread_.joinable()) {
      scan_thread_ = std::thread([this] { scan_loop(); });
    }
    scan_pending_ = true;
    scan_cv_.notify_one();
  }

  void scan_loop() {
    pthread_setname_np(pthread_self(), "frame-hint-scan");
    for (;;) {
      {
        std::unique_lock<std::mutex> hold(scan_lock_);
        scan_cv_.wait(hold, [this] { return scan_stop_ || scan_pending_; });
        if (scan_stop_) return;
        scan_pending_ = false;
        scan_running_ = true;
      }
      auto all = seams_.threads();
      std::vector<std::pair<int32_t, ThreadKind>> kinds;
      kinds.reserve(all.size());
      for (int32_t tid : all) kinds.emplace_back(tid, seams_.thread_kind(tid));
      std::vector<std::string> logs;
      {
        std::lock_guard<std::mutex> hold(lock_);
        if (!unsupported_ && !all.empty() && all != all_)
          apply_threads_locked(std::move(all), &kinds, reporter_tid_, &logs);
      }
      for (const std::string& line : logs) say_("%s", line.c_str());
      {
        std::lock_guard<std::mutex> hold(scan_lock_);
        scan_running_ = false;
      }
      scan_cv_.notify_all();
    }
  }

  // The log's one line for a refused session, for as long as none is taken (lock_ held).
  void refused(size_t asked, std::vector<std::string>* logs) {
    if (refused_) return;
    refused_ = true;
    char msg[128];
    snprintf(msg, sizeof msg, "the frame hint: the session of %zu threads was refused", asked);
    logs->emplace_back(msg);
  }

  // Once a second while presents are reported: the confirmed draws' median and longest time from
  // swap to picture, the target, and how many presents timed out without a draw (lock_ held;
  // formatted strings emitted after lock_ is released).
  void note(int64_t now, int64_t actual_ns, bool drawn, std::vector<std::string>* logs) {
    if (drawn) {
      if (times_.size() < kTimes) times_.push_back(actual_ns);
    } else {
      ++timed_out_;
    }
    if (!since_) since_ = now;
    if (now - since_ < kSecondNs) return;
    const double seconds = (now - since_) / 1e9;
    char msg[256];
    if (!times_.empty()) {
      std::sort(times_.begin(), times_.end());
      snprintf(msg, sizeof msg,
               "the frame hint: %zu frames in %.2f s took %.1f ms from swap to picture at the median "
               "(longest %.1f) against %.2f ms; %zu threads",
               times_.size(), seconds, times_[times_.size() / 2] / 1e6,
               times_.back() / 1e6, target_ns_ / 1e6, tids_.size());
    } else {
      snprintf(msg, sizeof msg,
               "the frame hint: 0 frames drawn in %.2f s against %.2f ms; %zu threads",
               seconds, target_ns_ / 1e6, tids_.size());
    }
    logs->emplace_back(msg);
    if (timed_out_) {
      snprintf(msg, sizeof msg,
               "the frame hint: %zu presents timed out waiting for the window's draw in %.2f s",
               timed_out_, seconds);
      logs->emplace_back(msg);
    }
    times_.clear();
    timed_out_ = 0;
    since_ = now;
  }

  void (*say_)(const char* fmt, ...);
  std::mutex lock_;  // all below (never acquired while holding scan_lock_; scan_lock_ never acquired under lock_)
  Seams seams_;
  bool loaded_ = false, refused_ = false, unsupported_ = false;
  bool graphics_pipeline_ = false;
  size_t graphics_cap_ = 0;
  void* manager_ = nullptr;
  void* session_ = nullptr;
  void* work_duration_ = nullptr;
  std::vector<int32_t> tids_;  // the session's, sorted
  std::vector<int32_t> all_;   // this process's, as last read
  int32_t reporter_tid_ = 0;
  int64_t threads_at_ = -1;     // when they were last read
  int64_t last_report_at_ = -1;
  int64_t last_spike_at_ = -1;
  int64_t last_launch_boost_at_ = -1;
  int64_t launch_floor_until_ = 0;
  int64_t last_actual_ns_ = -1;
  int64_t target_ns_ = 0;
  int64_t since_ = 0;
  std::vector<int64_t> times_;
  size_t timed_out_ = 0;

  // Async background /proc scanner (joined in ~FrameHint before member destruction).
  std::mutex scan_lock_;
  std::condition_variable scan_cv_;
  bool scan_stop_ = false;
  bool scan_pending_ = false;
  bool scan_running_ = false;
  std::thread scan_thread_;
};
