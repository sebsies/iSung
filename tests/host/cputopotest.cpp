// SPDX-License-Identifier: GPL-3.0-or-later

// Host test of cpufreq list parsing and big.LITTLE perflevel classification.
//   scripts/test-host.sh
#include <cstdio>
#include <initializer_list>
#include <thread>

#include "../../kernel/cpu_topo.h"
#include "../../kernel/launch_boost.h"

namespace idroid {
void logf(const char*, ...) {}
}  // namespace idroid

namespace cpu_topo = idroid::cpu_topo;
namespace launch_boost = idroid::launch_boost;

static int failures;

static void check(bool ok, const char* what) {
  printf("%s %s\n", ok ? "ok" : "FAIL", what);
  if (!ok) ++failures;
}

static cpu_topo::Policy make_policy(long max_khz, const char* list) {
  cpu_topo::Policy p{};
  p.max_khz = max_khz;
  CPU_ZERO(&p.mask);
  p.count = 0;
  cpu_topo::parse_cpu_list(list, &p.mask, &p.count);
  return p;
}

static bool has_exact_cpus(const cpu_set_t& set, std::initializer_list<int> want) {
  if (CPU_COUNT(&set) != static_cast<int>(want.size())) return false;
  for (int c : want) {
    if (!CPU_ISSET(c, &set)) return false;
  }
  return true;
}

int main() {
  // 1. parse_cpu_list: spaces, ranges, commas, duplicates, empty/whitespace
  {
    cpu_set_t s;
    CPU_ZERO(&s);
    int count = 0;
    cpu_topo::parse_cpu_list("  ", &s, &count);
    check(count == 0 && CPU_COUNT(&s) == 0, "parse_cpu_list empty");

    cpu_topo::parse_cpu_list("0 2-4,3, 6-7\n", &s, &count);
    check(count == 6 && has_exact_cpus(s, {0, 2, 3, 4, 6, 7}),
          "parse_cpu_list ranges spaces duplicates");
  }

  // 2. Exact 10% inclusive separation threshold (2,000,000 vs 2,200,000 kHz)
  {
    const cpu_topo::Policy p[] = {
        make_policy(2000000, "0-3"),
        make_policy(2200000, "4-7"),
    };
    const cpu_topo::Info r = cpu_topo::classify(8, p, 2);
    check(r.total == 8 && r.heterogeneous && r.p_cpus == 4 && r.e_cpus == 4,
          "exact 10% separation -> 2 levels");
    check(has_exact_cpus(r.e_mask, {0, 1, 2, 3}) && has_exact_cpus(r.p_mask, {4, 5, 6, 7}),
          "exact 10% masks");
  }

  // 3. Just below 10% separation (2,000,000 vs 2,199,999 kHz) -> single perflevel
  {
    const cpu_topo::Policy p[] = {
        make_policy(2000000, "0-3"),
        make_policy(2199999, "4-7"),
    };
    const cpu_topo::Info r = cpu_topo::classify(8, p, 2);
    check(r.total == 8 && !r.heterogeneous && r.p_cpus == 8 && r.e_cpus == 0,
          "below 10% separation -> 1 level");
    check(CPU_COUNT(&r.p_mask) == 0 && CPU_COUNT(&r.e_mask) == 0 &&
              has_exact_cpus(r.all_mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "below 10% fallback masks");
  }

  // 4. Exact 5% E-cluster tolerance (1,000,000 and 1,050,000 grouped together as E)
  {
    const cpu_topo::Policy p[] = {
        make_policy(1000000, "0-1"),
        make_policy(1050000, "2-3"),
        make_policy(2000000, "4-7"),
    };
    const cpu_topo::Info r = cpu_topo::classify(8, p, 3);
    check(r.heterogeneous && r.e_cpus == 4 && r.p_cpus == 4 &&
              has_exact_cpus(r.e_mask, {0, 1, 2, 3}) && has_exact_cpus(r.p_mask, {4, 5, 6, 7}),
          "exact 5% tolerance groups both E clusters");
  }

  // 5. Just above 5% (1,000,000 vs 1,050,001) -> 1,050,001 treated as Performance
  {
    const cpu_topo::Policy p[] = {
        make_policy(1000000, "0-1"),
        make_policy(1050001, "2-3"),
        make_policy(2000000, "4-7"),
    };
    const cpu_topo::Info r = cpu_topo::classify(8, p, 3);
    check(r.heterogeneous && r.e_cpus == 2 && r.p_cpus == 6 &&
              has_exact_cpus(r.e_mask, {0, 1}) && has_exact_cpus(r.p_mask, {2, 3, 4, 5, 6, 7}),
          "above 5% splits middle cluster to P");
  }

  // 6. Exynos 2400e 4-cluster 10-core layout (SM-S731N)
  {
    const cpu_topo::Policy p[] = {
        make_policy(1959000, "0 1 2 3"),
        make_policy(2592000, "4 5 6"),
        make_policy(2900000, "7 8"),
        make_policy(3207000, "9"),
    };
    const cpu_topo::Info r = cpu_topo::classify(10, p, 4);
    check(r.total == 10 && r.heterogeneous && r.p_cpus == 6 && r.e_cpus == 4,
          "Exynos 2400e 4-cluster -> 6 P / 4 E");
    check(has_exact_cpus(r.e_mask, {0, 1, 2, 3}) &&
              has_exact_cpus(r.p_mask, {4, 5, 6, 7, 8, 9}),
          "Exynos 2400e exact E/P masks");
  }

  // 7. Fallbacks: 0 policies, 1 policy, incomplete partition, overlapping policies
  {
    const cpu_topo::Info r0 = cpu_topo::classify(8, nullptr, 0);
    check(r0.total == 8 && !r0.heterogeneous && r0.p_cpus == 8 && r0.e_cpus == 0,
          "0 policies -> homogeneous fallback");

    const cpu_topo::Policy p1[] = {make_policy(2400000, "0-7")};
    const cpu_topo::Info r1 = cpu_topo::classify(8, p1, 1);
    check(r1.total == 8 && !r1.heterogeneous && r1.p_cpus == 8 && r1.e_cpus == 0,
          "1 policy -> homogeneous fallback");

    const cpu_topo::Policy pinc[] = {
        make_policy(1800000, "0-3"),
        make_policy(2600000, "4-5"),
    };
    const cpu_topo::Info rinc = cpu_topo::classify(8, pinc, 2);
    check(rinc.total == 8 && !rinc.heterogeneous && rinc.p_cpus == 8 && rinc.e_cpus == 0 &&
              CPU_COUNT(&rinc.p_mask) == 0 && CPU_COUNT(&rinc.e_mask) == 0,
          "incomplete partition -> homogeneous fallback");

    const cpu_topo::Policy pov[] = {
        make_policy(1800000, "0-3"),
        make_policy(2600000, "3-7"),
    };
    const cpu_topo::Info rov = cpu_topo::classify(8, pov, 2);
    check(rov.total == 8 && !rov.heterogeneous && rov.p_cpus == 8 && rov.e_cpus == 0 &&
              CPU_COUNT(&rov.p_mask) == 0 && CPU_COUNT(&rov.e_mask) == 0,
          "overlapping partition -> homogeneous fallback");
  }

  // 8. Live host/device init() invariants
  {
    const cpu_topo::Info& live = cpu_topo::info();
    check(live.total >= 1 && live.p_cpus + live.e_cpus == live.total,
          "live p_cpus + e_cpus == total");
    check(CPU_COUNT(&live.all_mask) == live.total, "live all_mask count == total");
    if (live.heterogeneous) {
      check(live.p_cpus > 0 && live.e_cpus > 0 &&
                CPU_COUNT(&live.p_mask) == live.p_cpus &&
                CPU_COUNT(&live.e_mask) == live.e_cpus,
            "live heterogeneous counts match masks");
    } else {
      check(live.p_cpus == live.total && live.e_cpus == 0 &&
                CPU_COUNT(&live.p_mask) == 0 && CPU_COUNT(&live.e_mask) == 0,
            "live homogeneous fallback invariants");
    }
    printf("cputopotest: live total=%d heterogeneous=%d p=%d e=%d\n", live.total,
           live.heterogeneous ? 1 : 0, live.p_cpus, live.e_cpus);
  }

  // 9. qos_max_parallelism (BSDTHREAD_CTL_QOS_MAX_PARALLELISM)
  {
    const cpu_topo::Policy p26[] = {
        make_policy(3628800, "0-5"),
        make_policy(4608000, "6-7"),
    };
    const cpu_topo::Info het = cpu_topo::classify(8, p26, 2);
    check(cpu_topo::qos_max_parallelism(het, 0, 0x3) == 2,
          "het 2P+6E realtime returns p_cpus");
    check(cpu_topo::qos_max_parallelism(het, 0, 0x2) == 2,
          "het 2P+6E realtime physical returns p_cpus");
    check(cpu_topo::qos_max_parallelism(het, 0, 0x6) == -2 &&
              cpu_topo::qos_max_parallelism(het, 0, 0x7) == -2,
          "het 2P+6E realtime cluster-shared returns ENOTSUP (-2)");
    check(cpu_topo::qos_max_parallelism(het, 1, 0x1) == 6 &&
              cpu_topo::qos_max_parallelism(het, 2, 0x1) == 6,
          "het 2P+6E maintenance/background return e_cpus");
    check(cpu_topo::qos_max_parallelism(het, 3, 0x1) == 8 &&
              cpu_topo::qos_max_parallelism(het, 4, 0x1) == 8 &&
              cpu_topo::qos_max_parallelism(het, 5, 0x1) == 8 &&
              cpu_topo::qos_max_parallelism(het, 6, 0x1) == 8,
          "het 2P+6E utility..user_interactive return total");
    check(cpu_topo::qos_max_parallelism(het, 2, 0x5) == -2 &&
              cpu_topo::qos_max_parallelism(het, 3, 0x5) == -2 &&
              cpu_topo::qos_max_parallelism(het, 6, 0x4) == -2,
          "het 2P+6E cluster-shared returns ENOTSUP (-2)");

    const cpu_topo::Info hom = cpu_topo::classify(8, nullptr, 0);
    check(cpu_topo::qos_max_parallelism(hom, 0, 0x3) == 8 &&
              cpu_topo::qos_max_parallelism(hom, 1, 0x1) == 8 &&
              cpu_topo::qos_max_parallelism(hom, 6, 0x1) == 8 &&
              cpu_topo::qos_max_parallelism(hom, 6, 0x5) == -2,
          "hom 8-core returns total and cluster-shared ENOTSUP (-2)");

    check(cpu_topo::qos_max_parallelism(het, 0, 0x8) == -1 &&
              cpu_topo::qos_max_parallelism(het, 1, 0x2) == -1 &&
              cpu_topo::qos_max_parallelism(het, 0, 0x1) == -1 &&
              cpu_topo::qos_max_parallelism(het, 7, 0x1) == -1,
          "invalid flags or qos return -1");
  }

  // 10. Cold-launch main-thread fast-core placement (launch_boost.h)
  {
    check(launch_boost::should_boost("/Applications/Preferences.app/Preferences", true),
          "launch_boost accepts system UI app");
    check(launch_boost::should_boost("/var/containers/Bundle/Application/1234/Demo.app/Demo", true),
          "launch_boost accepts user-installed app");
    check(!launch_boost::should_boost("/Applications/Preferences.app/Preferences", false),
          "launch_boost rejects non-app process type");
    check(!launch_boost::should_boost("/System/Library/CoreServices/SpringBoard.app/SpringBoard", true),
          "launch_boost excludes SpringBoard / CoreServices");
    check(!launch_boost::should_boost("/Applications/PosterBoard.app/PosterBoard", true) &&
              !launch_boost::should_boost("/Applications/Spotlight.app/Spotlight", true) &&
              !launch_boost::should_boost("/Applications/InputUI.app/InputUI", true) &&
              !launch_boost::should_boost(
                  "/Applications/WidgetRenderer_Default.app/WidgetRenderer_Default", true) &&
              !launch_boost::should_boost("/Applications/MomentsUIService.app/MomentsUIService", true) &&
              !launch_boost::should_boost("/Applications/AAUIViewService.app/AAUIViewService", true) &&
              !launch_boost::should_boost(
                  "/Applications/SystemVoiceAssistant.app/SystemVoiceAssistant", true) &&
              !launch_boost::should_boost(
                  "/System/Library/PrivateFrameworks/Foo.framework/Helper.app/Helper", true),
          "launch_boost excludes persistent shells, widget renderers, and background UI services");
    check(!launch_boost::should_boost(
              "/System/Library/ExtensionKit/Extensions/Widget.appex/Widget", true) &&
              !launch_boost::should_boost(
                  "/Applications/Maps.app/PlugIns/GeneralMapsWidget.appex/GeneralMapsWidget", true),
          "launch_boost excludes .appex extensions");
    check(!launch_boost::should_boost(nullptr, true) && !launch_boost::should_boost("", true),
          "launch_boost rejects null or empty paths");

    struct FakeAff {
      int64_t now = 1000000000LL;
      cpu_set_t mask{};
      cpu_set_t online{};
      cpu_set_t fallback{};
      bool online_ok = true;
      bool fail_next_set = false;
      int set_calls = 0;
      void (*on_set)(FakeAff&) = nullptr;
      void (*on_after_set)(FakeAff&) = nullptr;

      cpu_set_t effective() const {
        cpu_set_t eff{};
        CPU_AND(&eff, &mask, &online);
        return eff;
      }

      void set_online(const cpu_set_t& next_online) {
        online = next_online;
        cpu_set_t eff = effective();
        if (CPU_COUNT(&eff) == 0) mask = fallback;
      }
    };
    static FakeAff fake;
    auto set_mask = [](std::initializer_list<int> cpus) {
      cpu_set_t s{};
      CPU_ZERO(&s);
      for (int c : cpus) CPU_SET(c, &s);
      return s;
    };
    fake.fallback = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.online = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    const launch_boost::Seams saved_seams = launch_boost::seams();
    launch_boost::seams().now_ns = []() { return fake.now; };
    launch_boost::seams().getaffinity = [](pid_t, size_t, cpu_set_t* m) {
      *m = fake.effective();
      return 0;
    };
    launch_boost::seams().setaffinity = [](pid_t, size_t, const cpu_set_t* m) {
      if (fake.on_set) {
        auto hook = fake.on_set;
        fake.on_set = nullptr;
        hook(fake);
      }
      if (fake.fail_next_set) {
        fake.fail_next_set = false;
        errno = EPERM;
        return -1;
      }
      cpu_set_t eff{};
      CPU_AND(&eff, m, &fake.online);
      if (CPU_COUNT(&eff) == 0) {
        errno = EINVAL;
        return -1;
      }
      fake.mask = *m;
      ++fake.set_calls;
      if (fake.on_after_set) {
        auto hook = fake.on_after_set;
        fake.on_after_set = nullptr;
        hook(fake);
      }
      return 0;
    };
    launch_boost::seams().read_online = [](cpu_set_t* m) {
      if (!fake.online_ok) return false;
      *m = fake.online;
      return true;
    };

    const cpu_topo::Policy sm8850_p[] = {
        make_policy(3628800, "0-5"),
        make_policy(4608000, "6-7"),
    };
    const cpu_topo::Info sm8850 = cpu_topo::classify(8, sm8850_p, 2);
    const cpu_topo::Info hom = cpu_topo::classify(8, nullptr, 0);

    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.set_calls = 0;
    check(!launch_boost::begin_with(hom) && !launch_boost::active() && fake.set_calls == 0,
          "launch_boost no-op on homogeneous topology");
    fake.mask = set_mask({0, 1, 2, 3, 4, 5});
    check(!launch_boost::begin_with(sm8850) && !launch_boost::active() && fake.set_calls == 0,
          "launch_boost respects --e-cores restriction");
    fake.mask = set_mask({6, 7});
    check(!launch_boost::begin_with(sm8850) && !launch_boost::active() && fake.set_calls == 0,
          "launch_boost respects --p-cores restriction");

    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.now = 1000000000LL;
    check(launch_boost::begin_with(sm8850) && launch_boost::active() &&
              has_exact_cpus(fake.mask, {6, 7}),
          "launch_boost pins launching main thread to fast P-cores");

    {
      launch_boost::CloneGuard guard;
      check(has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
            "CloneGuard restores full affinity while cloning thread or process");
    }
    check(launch_boost::active() && has_exact_cpus(fake.mask, {6, 7}),
          "CloneGuard re-applies fast-core placement on parent before deadline");

    fake.now += launch_boost::kLimitNs - 1;
    launch_boost::tick();
    check(launch_boost::active() && has_exact_cpus(fake.mask, {6, 7}),
          "launch_boost stays active until deadline");
    fake.now += 1;
    launch_boost::tick();
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "launch_boost restores original affinity on deadline expiry");

    fake.now = 5000000000LL;
    check(launch_boost::begin_with(sm8850) && has_exact_cpus(fake.mask, {6, 7}),
          "launch_boost re-arms cleanly");
    {
      launch_boost::CloneGuard guard;
      fake.now += launch_boost::kLimitNs;
    }
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "CloneGuard does not re-apply placement after deadline passed");

    fake.now = 9000000000LL;
    check(launch_boost::begin_with(sm8850) && has_exact_cpus(fake.mask, {6, 7}),
          "launch_boost active before fork");
    {
      launch_boost::CloneGuard guard;
      guard.after_fork(true);
    }
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "fork child clears launch_boost state and keeps full affinity");

    fake.now = 12000000000LL;
    check(launch_boost::begin_with(sm8850) && has_exact_cpus(fake.mask, {6, 7}),
          "launch_boost active before external cpuset change");
    fake.mask = set_mask({0, 1, 2, 3});
    const int sets_before = fake.set_calls;
    launch_boost::end();
    check(!launch_boost::active() && fake.set_calls == sets_before &&
              has_exact_cpus(fake.mask, {0, 1, 2, 3}),
          "launch_boost::end preserves intervening external affinity change");

    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    check(launch_boost::begin_with(sm8850), "launch_boost re-armed for CloneGuard external test");
    fake.mask = set_mask({0, 1, 2, 3});
    const int sets_before_clone = fake.set_calls;
    {
      launch_boost::CloneGuard guard;
    }
    check(!launch_boost::active() && fake.set_calls == sets_before_clone &&
              has_exact_cpus(fake.mask, {0, 1, 2, 3}),
          "CloneGuard preserves intervening external affinity change and ends cleanly");

    // Hotplug modeling (getaffinity = mask & online):
    const cpu_topo::Policy p44[] = {
        make_policy(1800000, "0-3"),
        make_policy(3000000, "4-7"),
    };
    const cpu_topo::Info het44 = cpu_topo::classify(8, p44, 2);

    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6}));
    const int sets_before_offline = fake.set_calls;
    check(!launch_boost::begin_with(sm8850) && !launch_boost::active() &&
              fake.set_calls == sets_before_offline,
          "launch_boost skips pinning when only 1 P-core is online before begin_with");
    check(launch_boost::begin_with(het44) && launch_boost::active() &&
              has_exact_cpus(fake.effective(), {4, 5, 6}),
          "launch_boost pins to 3 online P-cores on 4P+4E when cpu7 is already offline");
    launch_boost::end();
    check(!launch_boost::active() && has_exact_cpus(fake.effective(), {0, 1, 2, 3, 4, 5, 6}),
          "launch_boost restores original effective mask on 4P+4E");

    fake.online = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.on_set = [](FakeAff& f) {
      cpu_set_t s{};
      CPU_ZERO(&s);
      for (int c = 0; c <= 6; ++c) CPU_SET(c, &s);
      f.set_online(s);
    };
    check(!launch_boost::begin_with(sm8850) && !launch_boost::active() &&
              has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}) &&
              has_exact_cpus(fake.effective(), {0, 1, 2, 3, 4, 5, 6}),
          "begin_with aborts and restores saved mask when P-core offlines during setaffinity");

    fake.online = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.on_set = [](FakeAff& f) {
      cpu_set_t s{};
      CPU_ZERO(&s);
      for (int c = 0; c <= 6; ++c) CPU_SET(c, &s);
      f.set_online(s);
    };
    check(launch_boost::begin_with(het44) && launch_boost::active() &&
              has_exact_cpus(fake.mask, {4, 5, 6}) && has_exact_cpus(fake.effective(), {4, 5, 6}),
          "begin_with tightens to remaining >= 2 online P-cores on 4P+4E hotplug race");
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6, 7}));
    launch_boost::end();
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "end restores full saved mask after tightened 4P+4E boost and cpu7 returning online");

    fake.online = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    check(launch_boost::begin_with(sm8850) && has_exact_cpus(fake.effective(), {6, 7}),
          "launch_boost armed on 2P+6E before mid-launch hotplug");
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6}));
    launch_boost::end();
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}) &&
              has_exact_cpus(fake.effective(), {0, 1, 2, 3, 4, 5, 6}),
          "launch_boost::end restores full saved mask when cpu7 offlined mid-launch");

    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6, 7}));
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    check(launch_boost::begin_with(sm8850), "launch_boost armed before CloneGuard hotplug");
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6}));
    {
      launch_boost::CloneGuard guard;
      check(has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
            "CloneGuard restores saved mask for child after mid-launch hotplug");
    }
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "CloneGuard abandons boost instead of re-pinning to a single online P-core");

    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6, 7}));
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    check(launch_boost::begin_with(sm8850), "launch_boost armed before external subset test");
    fake.mask = set_mask({6});
    const int sets_ext_sub_end = fake.set_calls;
    launch_boost::end();
    check(!launch_boost::active() && fake.set_calls == sets_ext_sub_end &&
              has_exact_cpus(fake.mask, {6}),
          "end preserves external single-core affinity when cpu7 is still online");

    fake.online_ok = false;
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6, 7}));
    fake.mask = set_mask({0, 1, 2, 3, 4, 5, 6, 7});
    check(launch_boost::begin_with(sm8850) && has_exact_cpus(fake.effective(), {6, 7}),
          "launch_boost works normally when /sys/devices/system/cpu/online is unreadable");
    launch_boost::end();
    check(!launch_boost::active() && has_exact_cpus(fake.mask, {0, 1, 2, 3, 4, 5, 6, 7}),
          "launch_boost restores cleanly when sysfs online is unreadable");

    fake.online_ok = true;
    fake.set_online(set_mask({0, 1, 2, 3, 4, 5, 6, 7}));
    launch_boost::seams() = saved_seams;

    cpu_set_t orig{};
    cpu_set_t live_fast{};
    if (sched_getaffinity(0, sizeof orig, &orig) == 0 &&
        launch_boost::choose_fast_cores(cpu_topo::info(), orig, &live_fast)) {
      check(launch_boost::begin("/Applications/Preferences.app/Preferences", true),
            "live launch_boost activates on heterogeneous host");
      cpu_set_t cur{};
      check(sched_getaffinity(0, sizeof cur, &cur) == 0 && CPU_EQUAL(&cur, &live_fast),
            "live main thread affinity matches p_mask");
      cpu_set_t child_mask{};
      {
        launch_boost::CloneGuard guard;
        std::thread worker([&] { sched_getaffinity(0, sizeof child_mask, &child_mask); });
        worker.join();
      }
      check(CPU_EQUAL(&child_mask, &orig), "live spawned worker thread inherits full original mask");
      launch_boost::end();
      check(!launch_boost::active() && sched_getaffinity(0, sizeof cur, &cur) == 0 &&
                CPU_EQUAL(&cur, &orig),
            "live launch_boost::end restores exact original affinity");
    }
  }

  printf("cputopotest: %s\n", failures == 0 ? "PASS" : "FAIL");
  return failures == 0 ? 0 : 1;
}
