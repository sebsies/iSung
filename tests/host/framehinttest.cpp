// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of the frame hint's timing, thread selection and fallback on service refusal.
//   scripts/test-host.sh
#include <pthread.h>
#include <sys/syscall.h>

#include <cstdarg>
#include <cstdio>
#include <string>
#include <vector>

#include "../../gpu/host/frame_hint.hpp"

static int failures;

static void check(bool ok, const char* what) {
  printf("%s %s\n", ok ? "ok" : "FAIL", what);
  if (!ok) ++failures;
}

namespace {

struct FakeConfig {
  std::vector<int32_t> tids;
  int64_t target = 0;
  bool graphics = false;
};

struct FakeWork {
  int64_t start = 0;
  int64_t total = 0;
  int64_t cpu = 0;
  int64_t gpu = 0;
};

// What the test's hint service is: its cap, the sessions it takes, and this process's threads.
struct Fake {
  std::vector<int32_t> threads;
  std::vector<int32_t> workers;  // the library's background threads among them
  std::vector<int32_t> window;   // the library's window thread among them
  std::vector<int32_t> frame;    // the core translation/display threads among them
  std::vector<int32_t> vgpu;     // the frame-critical vGPU control/queue/lane/surface threads
  int32_t self = 0;
  int64_t now = 0;
  int cap = 0;                                        // 0: no advertised limit
  size_t refuse_above = static_cast<size_t>(-1);      // sessions over more threads are refused
  int creates = 0, sets = 0, closes = 0, scans = 0;
  int64_t preferred_rate = 0;
  bool feature_sessions = true;
  bool feature_graphics_pipeline = true;
  size_t refuse_config_above = static_cast<size_t>(-1);
  int config_error = -EINVAL;
  bool config_ebusy_leak_session = false;
  int config_creates = 0, config_releases = 0;
  int work_creates = 0, work_releases = 0, report2_status = 0;
  struct ConfigAttempt {
    std::vector<int32_t> tids;
    int64_t target;
    bool graphics;
    int rc;
  };
  std::vector<ConfigAttempt> config_attempts;
  std::vector<int64_t> targets, reports;
  std::vector<FakeWork> reports2;
  struct WorkloadIncrease {
    bool cpu;
    bool gpu;
    std::string name;
  };
  std::vector<WorkloadIncrease> workload_increases;
  std::vector<WorkloadIncrease> workload_spikes;
  std::vector<size_t> asked;                        // each session's threads, as asked for
  std::vector<std::vector<int32_t>> made;           // each create attempt
  std::vector<std::vector<int32_t>> set_to;         // each setThreads'
  std::vector<std::string> log;
};

Fake* g;

std::vector<int32_t> seam_threads() { ++g->scans; return g->threads; }
int64_t seam_now() { return g->now; }
int32_t seam_self() { return g->self; }
FrameHint::ThreadKind seam_thread_kind(int32_t tid) {
  for (int32_t window : g->window)
    if (window == tid) return FrameHint::ThreadKind::kWindow;
  for (int32_t frame : g->frame)
    if (frame == tid) return FrameHint::ThreadKind::kFrame;
  for (int32_t vgpu : g->vgpu)
    if (vgpu == tid) return FrameHint::ThreadKind::kVgpu;
  for (int32_t worker : g->workers)
    if (worker == tid) return FrameHint::ThreadKind::kLibrary;
  return FrameHint::ThreadKind::kHost;
}
void* seam_create(void*, const int32_t* tids, size_t size, int64_t) {
  ++g->creates;
  g->asked.push_back(size);
  g->made.emplace_back(tids, tids + size);
  return size > g->refuse_above ? nullptr : static_cast<void*>(g);
}
int seam_update_target(void*, int64_t target) { g->targets.push_back(target); return 0; }
int seam_report(void*, int64_t actual) { g->reports.push_back(actual); return 0; }
void seam_close(void*) { ++g->closes; }
int seam_set_threads(void*, const pid_t* tids, size_t size) {
  ++g->sets;
  g->set_to.emplace_back(tids, tids + size);
  return size > g->refuse_above ? -1 : 0;
}
int seam_max_threads(void*) { return g->cap; }
int seam_notify_workload_increase(void*, bool cpu, bool gpu, const char* name) {
  g->workload_increases.push_back({cpu, gpu, name ? name : ""});
  return 0;
}
int seam_notify_workload_spike(void*, bool cpu, bool gpu, const char* name) {
  g->workload_spikes.push_back({cpu, gpu, name ? name : ""});
  return 0;
}
int64_t seam_preferred_rate(void*) { return g->preferred_rate; }
bool seam_feature_supported(int32_t feature) {
  if (feature == FrameHint::kFeatureSessions) return g->feature_sessions;
  if (feature == FrameHint::kFeatureGraphicsPipeline) return g->feature_graphics_pipeline;
  return false;
}
void* seam_config_create() {
  ++g->config_creates;
  return new FakeConfig();
}
void seam_config_release(void* cfg) {
  ++g->config_releases;
  delete static_cast<FakeConfig*>(cfg);
}
void seam_config_set_tids(void* cfg, const pid_t* tids, size_t size) {
  auto* c = static_cast<FakeConfig*>(cfg);
  c->tids.assign(tids, tids + size);
}
void seam_config_set_target(void* cfg, int64_t target) { static_cast<FakeConfig*>(cfg)->target = target; }
void seam_config_set_graphics_pipeline(void* cfg, bool enabled) {
  static_cast<FakeConfig*>(cfg)->graphics = enabled;
}
int seam_create_using_config(void*, void* cfg, void** session_out) {
  auto* c = static_cast<FakeConfig*>(cfg);
  const bool refused = c->tids.size() > g->refuse_config_above;
  const int rc = refused ? g->config_error : 0;
  g->config_attempts.push_back({c->tids, c->target, c->graphics, rc});
  if (rc != 0) {
    *session_out = (rc == EBUSY && g->config_ebusy_leak_session) ? static_cast<void*>(g) : nullptr;
    return rc;
  }
  *session_out = static_cast<void*>(g);
  return 0;
}
void* seam_work_create() {
  ++g->work_creates;
  return new FakeWork();
}
void seam_work_release(void* w) {
  ++g->work_releases;
  delete static_cast<FakeWork*>(w);
}
void seam_work_set_start(void* w, int64_t v) { static_cast<FakeWork*>(w)->start = v; }
void seam_work_set_total(void* w, int64_t v) { static_cast<FakeWork*>(w)->total = v; }
void seam_work_set_cpu(void* w, int64_t v) { static_cast<FakeWork*>(w)->cpu = v; }
void seam_work_set_gpu(void* w, int64_t v) { static_cast<FakeWork*>(w)->gpu = v; }
int seam_report2(void*, void* w) {
  if (g->report2_status != 0) return g->report2_status;
  g->reports2.push_back(*static_cast<FakeWork*>(w));
  return 0;
}

void seam_say(const char* fmt, ...) {
  char line[512];
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(line, sizeof line, fmt, ap);
  va_end(ap);
  g->log.push_back(line);
}

FrameHint::Seams test_seams() {
  FrameHint::Seams seams;
  seams.threads = seam_threads;
  seams.now = seam_now;
  seams.self = seam_self;
  seams.thread_kind = seam_thread_kind;
  seams.create = seam_create;
  seams.update_target = seam_update_target;
  seams.report = seam_report;
  seams.close = seam_close;
  seams.set_threads = seam_set_threads;
  seams.max_threads = seam_max_threads;
  seams.notify_workload_increase = seam_notify_workload_increase;
  return seams;
}

size_t logged(const char* text) {
  size_t n = 0;
  for (const std::string& line : g->log)
    if (line.find(text) != std::string::npos) ++n;
  return n;
}

// A second of a frame stream: a 5 ms frame against 120 Hz's target.
void second(FrameHint& hint) {
  g->now += 1000000000;
  hint.report(5000000, 8333333);
}

void test_frame_policy() {
  Fake fake;
  g = &fake;
  fake.threads = {101, 102, 103};
  fake.cap = 1;
  FrameHint hint(seam_say, test_seams(), &fake);
  hint.report(5000000, 8000000);
  check(fake.asked == std::vector<size_t>({3}), "ordinary session takes all threads despite a smaller graphics cap");
  fake.now = 250000000;
  hint.report(4000000, 8000000);
  fake.now += 250000001;
  hint.report(3000000, 8000000);
  fake.now += 10000000;
  hint.report(3000000, 16000000);
  check(fake.targets == std::vector<int64_t>({6000000, 12000000}), "target follows 75% of the frame period");
  check(fake.reports == std::vector<int64_t>({5000000, 4000000, 12000000, 3000000}),
        "only the first frame after more than 250 ms idle gets a boost");
  fake.now = 1999999999;
  hint.report(5000000, 16000000);
  check(fake.scans == 1 && logged("longest 5.0") == 1, "scan immediately and log measured frame times");
  fake.now++;
  hint.report(5000000, 16000000);
  check(fake.scans == 2 && fake.sets == 0, "refresh at two seconds with no change to the session");
}

void test_cap_after_refusal() {
  Fake fake;
  g = &fake;
  fake.self = 130;
  fake.cap = 5;
  fake.refuse_above = 5;
  for (int32_t tid = 101; tid <= 146; ++tid) fake.threads.push_back(tid);
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({32, 5}),
        "try the advertised five after 32 of the 46 were refused");
  check(fake.made.size() == 2 && fake.made[1].size() == 5 && fake.made[1][0] == 130,
        "and takes the thread reporting the frame first");
  check(logged("refused") == 0, "no final refusal");
}

void test_thread_cap() {
  Fake fake;
  g = &fake;
  fake.self = 130;
  for (int32_t tid = 101; tid <= 145; ++tid) fake.threads.push_back(tid);  // 45 threads, none refused
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({32}), "never more than 32 ids are handed over");
  check(fake.made[0].size() == 32 && fake.made[0][0] == 130 && fake.made[0].back() == 132,
        "over the cap, the preferred threads truncated: the reporter's first, then the host's in order");
  check(logged("takes 32 of the 45 threads") == 1, "one line for the truncated session");
  for (int32_t tid = 146; tid <= 150; ++tid) fake.threads.push_back(tid);
  second(hint);
  second(hint);
  check(fake.sets == 1 && fake.set_to[0].size() == 32,
        "a grown set is still capped at 32 through setThreads");
}

void test_refused_then_smaller() {
  Fake fake;
  g = &fake;
  fake.refuse_above = 5;
  for (int32_t tid = 101; tid <= 110; ++tid) fake.threads.push_back(tid);
  auto seams = test_seams();
  seams.max_threads = nullptr;
  FrameHint hint(seam_say, seams, &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({10, 5}), "10 threads were refused and 5 taken");
  check(fake.made.size() == 2 && fake.made[1] == std::vector<int32_t>({101, 102, 103, 104, 105}),
        "the session's 5 are the first of the set");
  check(logged("was refused") == 0, "a refusal that was recovered from is not a line of its own");
  check(logged("takes 5 of the 10 threads") == 1, "one line for the session that was taken");
}

void test_no_retry_while_threads_stand() {
  Fake fake;
  g = &fake;
  fake.refuse_above = 5;
  for (int32_t tid = 101; tid <= 110; ++tid) fake.threads.push_back(tid);
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  const int creates = fake.creates;
  for (int i = 0; i < 20; ++i) second(hint);
  check(fake.creates == creates && fake.sets == 0, "the session is not asked for again");
  check(logged("takes 5 of the 10 threads") == 1, "and no line is written again");
}

void test_all_refused_is_not_retried() {
  Fake fake;
  g = &fake;
  fake.refuse_above = 0;
  for (int32_t tid = 101; tid <= 110; ++tid) fake.threads.push_back(tid);
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({10, 5, 3, 2, 1}), "down to one thread, then nothing");
  for (int i = 0; i < 20; ++i) second(hint);
  check(fake.creates == 5, "no session is asked for again while the threads stand");
  check(logged("was refused") == 1, "one refusal line");
  fake.threads.push_back(111);
  second(hint);
  check(fake.scans == 11 && fake.creates == 5, "a refusal also respects the two-second scan interval");
  second(hint);
  check(fake.creates == 10 && fake.asked.size() == 10 && fake.asked[5] == 11,
        "a changed set asks once more, from its size down");
  check(logged("was refused") == 1, "still one refusal line");
}

void test_growth_after_a_session() {
  Fake fake;
  g = &fake;
  fake.cap = 5;
  fake.refuse_above = 5;
  fake.workers = {201, 202, 203, 301};
  fake.threads = {101, 102, 103, 201, 202, 203, 301};
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.made.size() == 2 && fake.made[1] == std::vector<int32_t>({101, 102, 103, 201, 202}),
        "the host's threads come before the library's workers");
  fake.threads = {101, 102, 103, 104, 105, 201, 202, 203, 301};
  second(hint);
  second(hint);
  check(fake.creates == 2 && fake.closes == 0, "the session is changed in place");
  check(fake.sets == 2 && fake.set_to[0] == fake.threads &&
        fake.set_to[1] == std::vector<int32_t>({101, 102, 103, 104, 105}),
        "and takes the new threads ahead of the workers");
  fake.refuse_above = 10;
  fake.threads.push_back(302);
  second(hint);
  second(hint);
  check(fake.sets == 3 && fake.set_to.back() == fake.threads, "a changed set can grow past the old fallback");
}

void test_recreate_without_set_threads() {
  Fake fake;
  g = &fake;
  fake.threads = {101, 102, 103, 104, 105, 106};
  fake.cap = 4;
  fake.refuse_above = 2;
  auto seams = test_seams();
  seams.set_threads = nullptr;
  FrameHint hint(seam_say, seams, &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({6, 4, 2}), "keep shrinking if the advertised count also fails");
  fake.threads.push_back(107);
  fake.refuse_above = 7;
  second(hint);
  second(hint);
  check(fake.closes == 1 && fake.sets == 0 && fake.made.back() == fake.threads,
        "without setThreads, recreate with the new full set");
}

void test_frame_threads_prioritized() {
  Fake fake;
  g = &fake;
  fake.self = 950;
  fake.cap = 5;
  fake.refuse_above = 5;
  fake.workers = {901, 902, 903, 904};  // the library's background (compile) threads
  fake.window = {915};                  // reims-vgpu.wind, last in TID order
  fake.frame = {911, 912, 913, 914};    // m2v-submit, m2v-complete, gpu-service, display-link
  fake.vgpu = {50, 51, 52};             // early-TID rvg-control, rvg-queue-, rvg-lane- threads
  fake.threads = {50, 51, 52, 950, 901, 911, 101, 902, 912, 102, 903, 913, 103, 904, 914, 104, 105, 915, 106};
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.asked == std::vector<size_t>({19, 5}), "a capped hint session falls back to five threads");
  check(fake.made.size() == 2 &&
            fake.made[1] == std::vector<int32_t>({950, 915, 911, 912, 913}),
        "the window thread is taken ahead of core frame threads, and early vGPU threads do not displace kFrame");
}

void test_vgpu_threads_above_host_and_workers() {
  Fake fake;
  g = &fake;
  fake.self = 950;
  fake.cap = 6;
  fake.refuse_above = 6;
  fake.workers = {901, 902};
  fake.window = {915};
  fake.frame = {911, 912};
  fake.vgpu = {801, 802, 803};
  fake.threads = {101, 102, 801, 802, 803, 901, 902, 911, 912, 915, 950};
  FrameHint hint(seam_say, test_seams(), &fake);
  second(hint);
  check(fake.made.size() == 2 &&
            fake.made[1] == std::vector<int32_t>({950, 915, 911, 912, 801, 802}),
        "kVgpu threads sit below kFrame and ahead of host and background library threads");
}

void test_workload_increase_on_idle_resume() {
  {
    Fake fake;
    g = &fake;
    fake.threads = {101, 102};
    FrameHint hint(seam_say, test_seams(), &fake);
    hint.report(4000000, 8000000);
    fake.now += 250000000;
    hint.report(4000000, 8000000);
    check(fake.workload_increases.empty(), "no workload increase notification at or under idle gap threshold");
    fake.now += 250000001;
    hint.report(3000000, 8000000);
    check(fake.workload_increases.size() == 1 && fake.workload_increases[0].cpu &&
              fake.workload_increases[0].gpu,
          "idle resume notifies CPU and GPU workload increase");
    fake.now += 10000000;
    hint.report(3000000, 8000000);
    check(fake.workload_increases.size() == 1, "active follow-up frames do not repeat workload increase");
  }

  {
    Fake legacy;
    g = &legacy;
    legacy.threads = {101, 102};
    auto seams = test_seams();
    seams.notify_workload_increase = nullptr;
    FrameHint legacy_hint(seam_say, seams, &legacy);
    legacy_hint.report(4000000, 8000000);
    legacy.now += 250000001;
    legacy_hint.report(3000000, 8000000);
    check(legacy.reports == std::vector<int64_t>({4000000, 12000000}),
          "without API 36 workload increase, idle resume still keeps boosted duration fallback");
  }
}

FrameHint::Seams api36_seams() {
  FrameHint::Seams seams = test_seams();
  seams.preferred_rate = seam_preferred_rate;
  seams.is_feature_supported = seam_feature_supported;
  seams.config_create = seam_config_create;
  seams.config_release = seam_config_release;
  seams.config_set_tids = seam_config_set_tids;
  seams.config_set_target = seam_config_set_target;
  seams.config_set_graphics_pipeline = seam_config_set_graphics_pipeline;
  seams.create_using_config = seam_create_using_config;
  seams.work_create = seam_work_create;
  seams.work_release = seam_work_release;
  seams.work_set_start = seam_work_set_start;
  seams.work_set_total = seam_work_set_total;
  seams.work_set_cpu = seam_work_set_cpu;
  seams.work_set_gpu = seam_work_set_gpu;
  seams.report2 = seam_report2;
  seams.notify_workload_spike = seam_notify_workload_spike;
  return seams;
}

void test_classify_comm_and_compile_threads() {
  check(FrameHint::classify_comm("rvg-helper") == FrameHint::ThreadKind::kVgpu &&
            FrameHint::classify_comm("rvg-helper-0") == FrameHint::ThreadKind::kVgpu,
        "rvg-helper threads classified as kVgpu");
  check(FrameHint::classify_comm("frame-hint-scan") == FrameHint::ThreadKind::kLibrary,
        "frame-hint-scan thread classified as background kLibrary");
  check(FrameHint::is_compile_thread("rvg-compile") && FrameHint::is_compile_thread("rvg-compile-0"),
        "is_compile_thread matches rvg-compile pool");
  check(!FrameHint::is_compile_thread("reims-vgpu.grap") && !FrameHint::is_compile_thread("rvg-queue-0"),
        "is_compile_thread excludes reims-vgpu.grap and queue threads");
}

void test_graphics_pipeline_config_fallback() {
  {
    Fake fake;
    g = &fake;
    fake.cap = 5;
    fake.refuse_above = 10;
    fake.threads = {101, 102, 103, 104, 105, 106, 107, 108, 109, 110};
    FrameHint hint(seam_say, api36_seams(), &fake);
    hint.report(4000000, 8000000);
    check(fake.config_attempts.empty() && fake.made.size() == 1 && fake.made[0].size() == 10,
          "ordinary full-thread ADPF session is preferred over GRAPHICS_PIPELINE when accepted");
  }

  {
    Fake fake;
    g = &fake;
    fake.cap = 5;
    fake.refuse_above = 5;
    fake.refuse_config_above = 4;
    fake.config_error = EBUSY;
    fake.config_ebusy_leak_session = true;
    fake.self = 911;
    fake.window = {915};
    fake.frame = {911, 912};
    fake.vgpu = {801, 802, 803};
    fake.workers = {901, 902};
    fake.threads = {101, 102, 801, 802, 803, 901, 902, 911, 912, 915};
    FrameHint hint(seam_say, api36_seams(), &fake);
    hint.report(4000000, 8000000);
    check(fake.config_attempts.size() == 2 && fake.config_attempts[0].graphics &&
              fake.config_attempts[0].tids.size() == 5 && fake.config_attempts[0].rc == EBUSY &&
              fake.config_attempts[1].rc == 0 &&
              fake.config_attempts[1].tids == std::vector<int32_t>({911, 915, 912, 801}),
          "GRAPHICS_PIPELINE fallback tries cap first, shrinks on EBUSY, and keeps top-ranked threads");
    check(fake.closes == 1 && fake.config_creates == fake.config_releases,
          "EBUSY leaked handle is closed and every ASessionCreationConfig is released");

    fake.frame.push_back(913);
    fake.threads.push_back(913);
    second(hint);
    second(hint);
    check(fake.sets == 1 && fake.set_to.back() == std::vector<int32_t>({911, 915, 912, 913}),
          "later updates keep live GRAPHICS_PIPELINE session capped via setThreads");
  }

  {
    Fake fake;
    g = &fake;
    fake.cap = 5;
    fake.refuse_above = 5;
    fake.refuse_config_above = 0;
    fake.config_error = ENOTSUP;
    fake.threads = {101, 102, 103, 104, 105, 106, 107, 108};
    FrameHint hint(seam_say, api36_seams(), &fake);
    hint.report(4000000, 8000000);
    check(fake.config_attempts.size() == 1 && fake.config_attempts[0].rc == ENOTSUP &&
              fake.made.size() == 2 && fake.made[1].size() == 5,
          "ENOTSUP from createSessionUsingConfig falls back immediately to ordinary createSession at cap");
  }
}

void test_split_work_duration2() {
  Fake fake;
  g = &fake;
  fake.now = 100000000;
  fake.threads = {101, 102};
  {
    FrameHint hint(seam_say, api36_seams(), &fake);
    hint.report(3000000, 8000000, 4500000);
    check(fake.reports2.size() == 1 && fake.reports2[0].start == 100000000 - 4500000 &&
              fake.reports2[0].total == 4500000 && fake.reports2[0].cpu == 3000000 &&
              fake.reports2[0].gpu == 4500000 && fake.reports.empty() && fake.work_creates == 1,
          "reportActualWorkDuration2 reports split CPU and GPU durations and reuses AWorkDuration");

    fake.now += 8000000;
    hint.report(2500000, 8000000, 0);
    check(fake.reports2.size() == 1 && fake.reports == std::vector<int64_t>({2500000}),
          "zero GPU duration uses legacy reportActualWorkDuration");

    fake.report2_status = -EINVAL;
    fake.now += 8000000;
    hint.report(2000000, 8000000, 3000000);
    check(fake.reports == std::vector<int64_t>({2500000, 2000000}),
          "reportActualWorkDuration2 failure falls back to legacy reportActualWorkDuration");
  }
  check(fake.work_releases == fake.work_creates && fake.work_releases == 1,
        "~FrameHint releases reused AWorkDuration");
}

void test_workload_spike_gating() {
  Fake fake;
  g = &fake;
  fake.threads = {101, 102};
  FrameHint hint(seam_say, api36_seams(), &fake);
  // Target is 75% of 8 ms = 6 ms; spike threshold is > 12 ms.
  hint.report(3000000, 8000000);
  check(fake.workload_spikes.empty(), "initial frame never fires workload spike");

  fake.now += 8000000;
  hint.report(13000000, 8000000, 1000000);
  check(fake.workload_spikes.size() == 1 && fake.workload_spikes[0].cpu &&
            !fake.workload_spikes[0].gpu,
        "sudden CPU spike after on-target frame fires CPU workload spike");

  fake.now += 8000000;
  hint.report(13000000, 8000000, 1000000);
  check(fake.workload_spikes.size() == 1,
        "sustained slow frames do not fire workload spike");

  fake.now += 8000000;
  hint.report(3000000, 8000000);
  fake.now += 100000000;
  hint.report(3000000, 8000000, 13000000);
  check(fake.workload_spikes.size() == 1,
        "workload spike respects 500 ms cooldown");

  for (int i = 0; i < 3; ++i) {
    fake.now += 200000000;  // keep each step <= 250 ms idle gap while advancing past 500 ms cooldown
    hint.report(3000000, 8000000);
  }
  fake.now += 8000000;
  hint.report(3000000, 8000000, 13000000);
  check(fake.workload_spikes.size() == 2 && !fake.workload_spikes[1].cpu &&
            fake.workload_spikes[1].gpu,
        "GPU spike after cooldown and on-target frame fires GPU-only workload spike");

  fake.now += 250000001;
  hint.report(13000000, 8000000, 13000000);
  check(fake.workload_increases.size() == 1 && fake.workload_spikes.size() == 2,
        "idle resume triggers workload increase instead of workload spike");
}

void test_preferred_rate_bailout() {
  Fake fake;
  g = &fake;
  fake.preferred_rate = -1;
  fake.threads = {101, 102};
  FrameHint hint(seam_say, api36_seams(), &fake);
  hint.report(4000000, 8000000);
  fake.now += 8000000;
  hint.report(4000000, 8000000);
  check(fake.scans == 0 && fake.creates == 0 && fake.reports.empty() &&
            logged("power HAL reports no hint session support") == 1,
        "negative preferred_rate bails out immediately with zero /proc scans and zero sessions");
}

void test_async_scan() {
  Fake fake;
  g = &fake;
  fake.threads = {101, 102};
  FrameHint::Seams seams = api36_seams();
  seams.async_scan = true;
  {
    FrameHint hint(seam_say, seams, &fake);
    hint.report(4000000, 8000000);
    check(fake.scans == 1 && fake.creates == 1 &&
              fake.made[0] == std::vector<int32_t>({101, 102}),
          "async_scan runs initial /proc scan synchronously");
    fake.threads = {101, 102, 103};
    fake.now += 2000000000;
    hint.report(4000000, 8000000);
    hint.wait_for_scan_idle();
    check(fake.scans == 2 && fake.sets == 1 &&
              fake.set_to.back() == std::vector<int32_t>({101, 102, 103}),
          "async_scan refreshes session threads on background thread after two seconds");
  }
}

void test_decoder_name() {
  Fake fake;
  g = &fake;
  const auto decoder = static_cast<int32_t>(syscall(SYS_gettid));
  fake.self = 10000001;
  fake.threads = {fake.self, 10000002, decoder};
  fake.refuse_above = 2;
  auto seams = test_seams();
  seams.thread_kind = nullptr;
  FrameHint hint(seam_say, seams, &fake);
  char saved[16] = {};
  pthread_getname_np(pthread_self(), saved, sizeof saved);
  pthread_setname_np(pthread_self(), "rvg-helper");
  second(hint);
  pthread_setname_np(pthread_self(), saved);
  check(fake.made.size() == 2 && fake.made.back() == std::vector<int32_t>({fake.self, decoder}),
        "a command buffer decoder helper precedes ordinary host threads");
}

void test_timeout_samples() {
  Fake fake;
  g = &fake;
  fake.threads = {101, 102};
  fake.now = 5000000000;
  FrameHint hint(seam_say, test_seams(), &fake);
  hint.report(5000000, 8000000);
  fake.now += 50000000;
  hint.report(50000000, 8000000, 0, false);
  check(fake.reports == std::vector<int64_t>({5000000, 50000000}),
        "a timed-out present still reports its elapsed time to the hint service");
  fake.now += 950000000;
  hint.report(6000000, 8000000);
  check(logged("2 frames in") == 1 && logged("longest 6.0") == 1 && logged("longest 50.0") == 0,
        "only confirmed draws enter swap-to-picture median and longest times");
  check(logged("1 presents timed out") == 1,
        "timed-out presents are counted separately");

  Fake only_timeouts;
  g = &only_timeouts;
  only_timeouts.threads = {101};
  only_timeouts.now = 1000000000;
  FrameHint timeout_hint(seam_say, test_seams(), &only_timeouts);
  timeout_hint.report(50000000, 8000000, 0, false);
  only_timeouts.now += 1000000000;
  timeout_hint.report(50000000, 8000000, 0, false);
  check(only_timeouts.reports.size() == 2 && logged("0 frames drawn") == 1 &&
            logged("2 presents timed out") == 1,
        "a second of only timeouts logs them without a swap-to-picture sample");
}

void test_launch_boost() {
  constexpr int64_t ms = 1000000;
  constexpr int64_t period = 8333333;           // 120 Hz
  constexpr int64_t target = (period * 3) / 4;  // 6.25 ms

  // 1) Immediate boost after session exists, launch floor bridges short frames, cooldown gates bursts.
  {
    Fake fake;
    g = &fake;
    fake.threads = {101};
    FrameHint hint(seam_say, test_seams(), &fake);

    // Pre-first-frame notify_launch must not create a session or notify prematurely.
    hint.notify_launch();
    check(fake.creates == 0 && fake.workload_increases.empty() && fake.reports.empty(),
          "launch boost before first frame does not create session prematurely");

    fake.now = 1000 * ms;
    hint.report(1 * ms, period);
    fake.workload_increases.clear();
    fake.reports.clear();

    fake.now += 5 * ms;
    hint.notify_launch();
    check(fake.workload_increases.size() == 1 &&
              fake.workload_increases[0].name == "idroid-launch" &&
              fake.workload_increases[0].cpu && fake.workload_increases[0].gpu,
          "notify_launch emits idroid-launch workload increase immediately");
    check(fake.reports.size() == 1 && fake.reports.back() == target * 2,
          "notify_launch immediately reports 2x target work duration");

    // Short frame within 100 ms floor is raised to 2x target.
    fake.now += 20 * ms;
    hint.report(1 * ms, period);
    check(fake.reports.back() == target * 2,
          "launch floor bridges short frames within 100 ms");

    // Burst launch inside 100 ms cooldown is ignored.
    fake.workload_increases.clear();
    fake.reports.clear();
    fake.now += 20 * ms;
    hint.notify_launch();
    check(fake.workload_increases.empty() && fake.reports.empty(),
          "notify_launch ignores burst calls within 100 ms cooldown");

    // After floor expires (>100 ms), short frame reports its real duration.
    fake.now += 70 * ms;
    hint.report(1 * ms, period);
    check(fake.reports.back() == 1 * ms,
          "launch floor clears cleanly after 100 ms");

    // After cooldown expires, another launch boosts again.
    fake.workload_increases.clear();
    fake.reports.clear();
    hint.notify_launch();
    check(fake.workload_increases.size() == 1 && fake.reports.size() == 1 &&
              fake.reports.back() == target * 2,
          "notify_launch boosts again after cooldown expires");
  }

  // 2) Unsupported HAL stays silent.
  {
    Fake fake;
    g = &fake;
    fake.preferred_rate = -1;
    fake.threads = {101};
    FrameHint hint(seam_say, api36_seams(), &fake);
    hint.report(1 * ms, period);
    fake.workload_increases.clear();
    fake.reports.clear();
    hint.notify_launch();
    check(fake.workload_increases.empty() && fake.reports.empty(),
          "notify_launch is a no-op when power HAL has no hint sessions");
  }
}

}  // namespace

int main() {
  test_frame_policy();
  test_timeout_samples();
  test_thread_cap();
  test_cap_after_refusal();
  test_refused_then_smaller();
  test_no_retry_while_threads_stand();
  test_all_refused_is_not_retried();
  test_growth_after_a_session();
  test_recreate_without_set_threads();
  test_frame_threads_prioritized();
  test_workload_increase_on_idle_resume();
  test_vgpu_threads_above_host_and_workers();
  test_decoder_name();
  test_classify_comm_and_compile_threads();
  test_graphics_pipeline_config_fallback();
  test_split_work_duration2();
  test_workload_spike_gating();
  test_preferred_rate_bailout();
  test_async_scan();
  test_launch_boost();
  if (failures) {
    fprintf(stderr, "%d failed\n", failures);
    return 1;
  }
  printf("all passed\n");
  return 0;
}
