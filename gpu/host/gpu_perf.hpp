// SPDX-License-Identifier: GPL-3.0-or-later

// The big.LITTLE placement of the host's frame threads: a thread that wakes for every frame gets
// render priority, and on a heterogeneous CPU the performance cores. The ADPF session those
// threads report their frames to is FrameHint's (frame_hint.hpp), which keeps the process's one
// session and times each frame from the compositor's swap to the window's picture.
//
// The P set is read from the CPU's cpufreq policies: the CPUs of the policies whose top frequency
// is not within a twentieth of the slowest cluster's are the performance cores, and they are the
// ones the frame threads are pinned to. Two things about that reading decide whether the
// placement happens at all, and both are silent when they go wrong (the first version of this
// logged nothing):
//
// - The policies name their CPUs from `related_cpus`, which lists every CPU of the cluster, not
//   only the ones that are online now. A mask with an offline CPU is not the end of the world on
//   its own (the kernel intersects it with what may run), but it is the wrong mask to log, and it
//   is the whole mask that is refused when nothing of it may run (EINVAL, e.g. Android gives an
//   app a cpuset). So the plan is the policies' CPUs, intersected with the CPUs that are online
//   and with those this process may run on at all (/proc/self/status's Cpus_allowed_list).
// - A "P set" of every CPU is no placement: pinning to all of them is a no-op with the cost of
//   two syscalls a thread and a mask that goes stale as the CPU goes offline. A symmetric CPU has
//   no P set at all, and neither has a CPU whose one faster cluster is offline.
//
// FrameHint classifies the library, translator and display threads by their kernel names.
// The host also places its client threads, which carry requests from guest processes.
//
// A Snapdragon 8s Gen 4 (SM8735: 1x Cortex-X4 at 3.21 GHz, 3x A720 at 3.0, 2x A720 at 2.8, 2x
// A720 at 2.02) has four policies, 2.02 to 3.21 GHz, so its P set is six of its eight cores: the
// two slowest A720s are left to the guest's own work. This is the layout the phone in
// docs/gpu/soc-cpu-placement.md has, where the numbers a run prints are read from.
#pragma once
#include "frame_hint.hpp"

#include <dirent.h>
#include <fcntl.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/types.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

// One cpufreq policy: the highest frequency its CPUs reach (kHz), and the CPUs it names.
struct GpuPolicy {
  long max_khz = 0;
  std::vector<int> cpus;
};

// The plan a CPU's policies and the CPUs that may run give: the performance cores, background
// cores for shader compilers, and one line saying how they were read, for the log.
struct GpuPlan {
  bool has_p_cores = false;
  bool has_bg_cores = false;
  std::vector<int> cpus;
  std::vector<int> bg_cpus;
  long min_khz = 0;
  long max_khz = 0;
  std::string why;
};

// "0-3,5,7" (sysfs's Cpus_allowed_list and online) as the CPUs it names. An empty list for
// nothing it can read.
inline std::vector<int> gpu_parse_cpulist(const char* text) {
  std::vector<int> cpus;
  const char* p = text;
  while (p && *p) {
    while (*p == ' ' || *p == ',' || *p == '\t' || *p == '\n' || *p == '\r') ++p;
    if (!*p) break;
    char* end = nullptr;
    long a = strtol(p, &end, 10);
    if (end == p) break;
    p = end;
    long b = a;
    if (*p == '-') {
      b = strtol(p + 1, &end, 10);
      if (end == p + 1) break;
      p = end;
    }
    for (long c = a; c <= b; ++c) cpus.push_back(static_cast<int>(c));
  }
  return cpus;
}

// The CPUs of `cpuset` that are online now. A cpuset is a mask, not a promise: the kernel keeps
// the bit of a CPU that has since gone offline, and a mask naming an offline CPU is not the mask
// to pin onto (it is refused whole when nothing of it may run). Either list alone when the other
// is empty, which is what a host that could not read one of them has.
inline std::vector<int> gpu_online(const std::vector<int>& cpuset,
                                   const std::vector<int>& online) {
  if (cpuset.empty()) return online;
  if (online.empty()) return cpuset;
  std::unordered_set<int> up(online.begin(), online.end());
  std::vector<int> both;
  for (int c : cpuset)
    if (up.count(c)) both.push_back(c);
  return both;
}

// The plan from the CPU's policies (`policies`) and the CPUs a thread of this process may run on
// (`allowed`, usually the online CPUs of its cpuset). A policy keeps only the CPUs in `allowed`;
// one with none left names nothing that can run now and is dropped.
inline GpuPlan gpu_plan(const std::vector<GpuPolicy>& policies, const std::vector<int>& allowed) {
  GpuPlan plan;
  std::unordered_set<int> may_run(allowed.begin(), allowed.end());
  std::vector<GpuPolicy> live;
  for (const GpuPolicy& p : policies) {
    if (p.max_khz <= 0) continue;
    GpuPolicy q{p.max_khz, {}};
    for (int c : p.cpus)
      if (may_run.count(c)) q.cpus.push_back(c);
    if (q.cpus.empty()) continue;
    live.push_back(std::move(q));
  }
  char line[256];
  if (live.empty()) {
    // Nothing of the policies may run: a container or a VM whose CPU reports no cpufreq, an
    // app whose cpuset shares no CPU with them, or a host that could not read them at all.
    snprintf(line, sizeof line, "none (%s)", policies.empty()
                 ? "no cpufreq policy to read: a virtual CPU, or a kernel without cpufreq"
                 : "no cluster of the policies may run in this process's cpuset");
    plan.why = line;
    return plan;
  }
  if (live.size() == 1) {
    snprintf(line, sizeof line, "none (one cluster that may run now: %zu CPUs at %ld kHz)",
             live[0].cpus.size(), live[0].max_khz);
    plan.why = line;
    return plan;
  }
  long min_khz = 0, max_khz = 0;
  size_t total = 0;
  for (const GpuPolicy& p : live) {
    if (!min_khz || p.max_khz < min_khz) min_khz = p.max_khz;
    if (p.max_khz > max_khz) max_khz = p.max_khz;
    total += p.cpus.size();
  }
  plan.min_khz = min_khz;
  plan.max_khz = max_khz;
  // Two speeds within a tenth of each other: a symmetric CPU, whose threads all run as fast
  // anywhere. (A tenth is the widest spread a cluster's own cores have, the turbo bins of one
  // design.)
  if (max_khz <= min_khz + min_khz / 10) {
    snprintf(line, sizeof line, "none (a symmetric CPU: %zu CPUs at %ld kHz)", total, min_khz);
    plan.why = line;
    return plan;
  }
  // The slowest cluster(s) within a twentieth of min_khz hold background work (such as shader
  // compilation) off any faster Prime/Performance cores; the rest form the P set.
  std::unordered_set<int> p_set, bg_set;
  for (const GpuPolicy& p : live) {
    if (p.max_khz <= min_khz + min_khz / 20) {
      for (int c : p.cpus) bg_set.insert(c);
      continue;
    }
    for (int c : p.cpus) p_set.insert(c);
  }
  if (!p_set.empty() && bg_set.size() >= 2) {
    plan.bg_cpus.assign(bg_set.begin(), bg_set.end());
    std::sort(plan.bg_cpus.begin(), plan.bg_cpus.end());
    plan.has_bg_cores = true;
  }
  // Fewer than four P cores (e.g. 2+6 Snapdragon 8 Elite with 2 Prime + 6 Performance): do not
  // pin frame threads into fewer than four cores, while still keeping plan.bg_cpus so background
  // shader compiles stay isolated from the Prime cores.
  if (p_set.size() < 4) {
    snprintf(line, sizeof line, "none (the P set is %zu of %zu CPUs: fewer than four)", p_set.size(),
             total);
    plan.why = line;
    return plan;
  }
  plan.cpus.assign(p_set.begin(), p_set.end());
  std::sort(plan.cpus.begin(), plan.cpus.end());
  plan.has_p_cores = true;
  snprintf(line, sizeof line, "the P set is %zu of the %zu CPUs that may run (%ld to %ld MHz)",
           plan.cpus.size(), total, min_khz / 1000, max_khz / 1000);
  plan.why = line;
  return plan;
}

// The big.LITTLE placement of this process's render and display threads.
class GpuPerf {
 public:
  // A thread of this process, by the name the kernel gives it (its comm).
  struct Thread {
    int32_t tid = 0;
    std::string comm;
  };

  // What the platform gives and a test does not: the CPU's policies, the CPUs this process may
  // run on, this process's threads, the two calls that place one, and a clock.
  struct Seams {
    std::vector<GpuPolicy> (*policies)() = nullptr;
    std::vector<int> (*allowed)() = nullptr;
    std::vector<Thread> (*threads)() = nullptr;
    int (*set_nice)(int32_t tid, int nice_val) = nullptr;                  // 0 and its errno follow a success
    int (*set_cpus)(int32_t tid, const std::vector<int>& cpus) = nullptr;  // the same
    std::chrono::steady_clock::time_point (*now)() = nullptr;
  };

  // `say` writes a line of the host's log.
  explicit GpuPerf(void (*say)(const char* fmt, ...)) : say_(say) { defaults(); }
  // A test's: the CPU and the process as `seams` gives them.
  GpuPerf(void (*say)(const char* fmt, ...), const Seams& seams) : say_(say), seams_(seams) {}

  // The plan, once: logs how the CPU's clusters were read, or why there is no placement.
  void init() {
    std::lock_guard<std::mutex> hold(lock_);
    plan_locked();
  }

  // Whether a placement is planned at all (the P set from init).
  bool has_p_cores() const { return plan_.has_p_cores; }
  const std::vector<int>& p_cpus() const { return plan_.cpus; }
  bool has_bg_cores() const { return plan_.has_bg_cores; }
  const std::vector<int>& bg_cpus() const { return plan_.bg_cpus; }

  // Which of a placement's two calls a thread refused, and with what errno.
  struct Refusal {
    bool refused = false;
    bool affinity = false;  // the pin; otherwise the render priority
    int error = 0;
  };

  // Whether the thread took the whole placement: a process Android has restricted to another CPU
  // set can refuse the affinity, and a refusal is retried by the next scan. `refused` says which
  // call said no, when one did.
  bool boost_tid(int32_t tid, int nice_val, bool pin_p, Refusal* refused = nullptr) {
    Refusal r;
    if (seams_.set_nice(tid, nice_val) != 0) {
      r.refused = true;
      r.error = errno;
    }
    if (pin_p && plan_.has_p_cores && seams_.set_cpus(tid, plan_.cpus) != 0) {
      // Both refused: the affinity is the one worth naming.
      r.refused = true;
      r.affinity = true;
      r.error = errno;
    }
    if (refused) *refused = r;
    return !r.refused;
  }

  // Keeps shader compile workers at low priority (+10) and, on heterogeneous SoCs (including 2+6
  // all-big layouts), off the fastest Prime/Performance cluster so compiles do not preempt frame
  // threads.
  bool deprioritize_tid(int32_t tid, Refusal* refused = nullptr) {
    Refusal r;
    if (seams_.set_nice(tid, 10) != 0) {
      r.refused = true;
      r.error = errno;
    }
    if (plan_.has_bg_cores && seams_.set_cpus(tid, plan_.bg_cpus) != 0) {
      r.refused = true;
      r.affinity = true;
      r.error = errno;
    }
    if (refused) *refused = r;
    return !r.refused;
  }

  // Places one newly started/named thread immediately without waiting for the 500 ms /proc scan.
  bool place_thread(int32_t tid, const std::string& comm) {
    std::lock_guard<std::mutex> hold(lock_);
    plan_locked();
    return place_thread_locked(tid, comm);
  }

  // Each thread of this process whose work is a frame's or a shader compiler's. QueueCreate
  // bursts call this often: a full scan waits 500 ms after the last (the first always scans),
  // and a thread it has placed is not placed again unless its TID now names another thread.
  void apply_placement() {
    std::lock_guard<std::mutex> hold(lock_);
    plan_locked();
    const auto now = seams_.now();
    if (!placed_at_.time_since_epoch().count() || now - placed_at_ >= std::chrono::milliseconds(500))
      placed_at_ = now;
    else
      return;
    std::unordered_set<int32_t> live;
    for (const Thread& t : seams_.threads()) {
      live.insert(t.tid);
      place_thread_locked(t.tid, t.comm);
    }
    for (auto it = boosted_.begin(); it != boosted_.end();)
      if (live.count(it->first)) ++it; else it = boosted_.erase(it);
  }

  // Whether `comm` is a thread whose work is a frame's: listed by name, because Linux truncates a
  // thread's comm to 15 bytes, and the background compile pool shares the window thread's prefix.
  static bool is_frame_thread(const std::string& comm) {
    const auto kind = FrameHint::classify_comm(comm.c_str());
    return kind == FrameHint::ThreadKind::kWindow || kind == FrameHint::ThreadKind::kFrame ||
           kind == FrameHint::ThreadKind::kVgpu || comm.compare(0, 11, "gpu-client-") == 0;
  }

  static bool is_compile_thread(const std::string& comm) {
    return FrameHint::is_compile_thread(comm.c_str());
  }

  const GpuPlan& plan() const { return plan_; }

 private:
  bool place_thread_locked(int32_t tid, const std::string& comm) {
    const bool frame = is_frame_thread(comm);
    const bool compile = !frame && is_compile_thread(comm);
    if (!frame && !compile) return false;
    auto it = boosted_.find(tid);
    if (it != boosted_.end() && it->second == comm) return true;
    Refusal refused;
    const bool ok = frame ? boost_tid(tid, -8, true, &refused) : deprioritize_tid(tid, &refused);
    if (ok) {
      boosted_[tid] = comm;
      return true;
    }
    if (refused.refused) {
      int& seen = refused.affinity ? affinity_refusals_ : nice_refusals_;
      if (seen < 3) {
        ++seen;
        say_("the CPU placement: %s for %s (%d) on tid %d was refused; the next scan tries it again",
             refused.affinity ? "the affinity" : (frame ? "the render priority" : "the compile priority"),
             comm.c_str(), refused.error, static_cast<int>(tid));
      }
    }
    return false;
  }

  // The plan, once, and its lines of log: init and the first scan both come through here, so
  // a host that never calls init still says which case it is in.
  void plan_locked() {
    if (planned_) return;
    planned_ = true;
    plan_ = gpu_plan(seams_.policies(), seams_.allowed());
    if (!plan_.has_p_cores) {
      say_("the CPU placement: %s", plan_.why.c_str());
    } else {
      std::string cpus = format_cpus(plan_.cpus);
      say_("the CPU placement: %s; the frame threads get nice -8 on cpu %s", plan_.why.c_str(),
           cpus.c_str());
    }
    if (plan_.has_bg_cores) {
      std::string bg = format_cpus(plan_.bg_cpus);
      say_("the CPU placement: shader compile threads get nice +10 on cpu %s", bg.c_str());
    }
  }

  void defaults() {
    seams_.policies = &GpuPerf::sysfs_policies;
    seams_.allowed = &GpuPerf::self_allowed;
    seams_.threads = &GpuPerf::self_threads;
    seams_.set_nice = &GpuPerf::sys_set_nice;
    seams_.set_cpus = &GpuPerf::sys_set_cpus;
    seams_.now = &GpuPerf::steady_now;
  }

  // "0-2,5" from the CPUs, for the log.
  static std::string format_cpus(const std::vector<int>& cpus) {
    std::string out;
    size_t i = 0;
    while (i < cpus.size()) {
      size_t j = i;
      while (j + 1 < cpus.size() && cpus[j + 1] == cpus[j] + 1) ++j;
      char part[32];
      if (i == j)
        snprintf(part, sizeof part, "%d", cpus[i]);
      else
        snprintf(part, sizeof part, "%d-%d", cpus[i], cpus[j]);
      if (!out.empty()) out += ",";
      out += part;
      i = j + 1;
    }
    return out;
  }

  // A number sysfs holds, or 0.
  static long read_number(const char* path) {
    FILE* f = fopen(path, "r");
    if (!f) return 0;
    long v = 0;
    if (fscanf(f, "%ld", &v) != 1) v = 0;
    fclose(f);
    return v;
  }

  static std::string read_text(const char* path) {
    std::string text;
    FILE* f = fopen(path, "r");
    if (!f) return text;
    char buf[256];
    size_t n = fread(buf, 1, sizeof buf - 1, f);
    fclose(f);
    buf[n] = '\0';
    text = buf;
    return text;
  }

  // The CPU's cpufreq policies: each policy's top frequency and the CPUs it names.
  static std::vector<GpuPolicy> sysfs_policies() {
    std::vector<GpuPolicy> policies;
    DIR* d = opendir("/sys/devices/system/cpu/cpufreq");
    if (!d) return policies;
    while (dirent* e = readdir(d)) {
      if (strncmp(e->d_name, "policy", 6) != 0) continue;
      char path[256];
      snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%.32s/cpuinfo_max_freq",
               e->d_name);
      long khz = read_number(path);
      if (khz <= 0) continue;
      snprintf(path, sizeof path, "/sys/devices/system/cpu/cpufreq/%.32s/related_cpus", e->d_name);
      std::string cpus = read_text(path);
      if (cpus.empty()) continue;
      GpuPolicy p;
      p.max_khz = khz;
      p.cpus = gpu_parse_cpulist(cpus.c_str());
      if (p.cpus.empty()) continue;
      policies.push_back(std::move(p));
    }
    closedir(d);
    return policies;
  }

  // The CPUs this process's threads may run on: the online ones of its cpuset. /proc/self/status's
  // Cpus_allowed_list is the cpuset, which Android's system server sets per app; the CPU's online
  // set is /sys/devices/system/cpu/online. Either alone when the other cannot be read.
  static std::vector<int> self_allowed() {
    std::vector<int> cpus;
    FILE* f = fopen("/proc/self/status", "r");
    if (f) {
      char line[512];
      while (fgets(line, sizeof line, f)) {
        if (strncmp(line, "Cpus_allowed_list:", 18) != 0) continue;
        cpus = gpu_parse_cpulist(line + 18);
        break;
      }
      fclose(f);
    }
    std::string text = read_text("/sys/devices/system/cpu/online");
    return gpu_online(cpus, gpu_parse_cpulist(text.c_str()));
  }

  // This process's threads, by TID and comm.
  static std::vector<Thread> self_threads() {
    std::vector<Thread> threads;
    DIR* d = opendir("/proc/self/task");
    if (!d) return threads;
    while (dirent* e = readdir(d)) {
      if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
      char path[96];
      snprintf(path, sizeof path, "/proc/self/task/%.12s/comm", e->d_name);
      std::string comm = read_text(path);
      while (!comm.empty() && (comm.back() == '\n' || comm.back() == '\r')) comm.pop_back();
      Thread t;
      t.tid = static_cast<int32_t>(atoi(e->d_name));
      t.comm = comm;
      threads.push_back(std::move(t));
    }
    closedir(d);
    return threads;
  }

  static int sys_set_nice(int32_t tid, int nice_val) {
    return setpriority(PRIO_PROCESS, static_cast<id_t>(tid), nice_val);
  }

  static int sys_set_cpus(int32_t tid, const std::vector<int>& cpus) {
    cpu_set_t mask;
    CPU_ZERO(&mask);
    for (int c : cpus) {
      if (c < 0 || c >= CPU_SETSIZE) continue;
      CPU_SET(c, &mask);
    }
    if (CPU_COUNT(&mask) == 0) {
      errno = EINVAL;
      return -1;
    }
    return sched_setaffinity(tid, sizeof mask, &mask);
  }

  static std::chrono::steady_clock::time_point steady_now() { return std::chrono::steady_clock::now(); }

  void (*say_)(const char* fmt, ...) = nullptr;
  Seams seams_{};
  std::mutex lock_;  // one look at /proc at a time
  GpuPlan plan_{};
  bool planned_ = false;
  int nice_refusals_ = 0;      // under lock: what a refusal of each call has said, three times each
  int affinity_refusals_ = 0;
  // Under lock: each thread already given render priority, by the name it had: a thread whose TID
  // the kernel gives to another is not mistaken for the one that had it.
  std::unordered_map<int32_t, std::string> boosted_;
  std::chrono::steady_clock::time_point placed_at_{};  // under lock: the last full scan
};
