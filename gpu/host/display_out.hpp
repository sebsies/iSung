// SPDX-License-Identifier: GPL-3.0-or-later

// The host's end of the display link (kernel/display_link.h): the window the library presents
// the panel's pictures into, and each picture's way to the app as the buffer it was drawn in.
//
// The window is an AImageReader's: a buffer queue this process consumes. The library's swapchain
// on it gives each presented frame as an image whose AHardwareBuffer goes to the app, which
// sets it on its panel layer and says when it is off the screen; then the image goes back to
// the queue. Nothing reads or copies a pixel here.
//
// The app listens on a socket this process (adb's shell user) may not connect to, so a relay
// run as the app's user carries the packets: `relay` is its command line, to which the number
// of the inherited socket is appended.
#pragma once
#include <android/data_space.h>
#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <media/NdkImageReader.h>
#include <reims_vgpu.h>

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/wait.h>
#include <unistd.h>

#include <chrono>
#include <condition_variable>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#include "display_link.h"

class DisplayOut {
 public:
  // `say` writes a line of the host's log.
  explicit DisplayOut(void (*say)(const char* fmt, ...)) : say_(say) {}

  bool start(uint32_t width, uint32_t height, const std::string& relay, bool verbose = false) {
    width_ = width, height_ = height, relay_ = relay, verbose_ = verbose;
    const char* drv = getenv("IDROID_VULKAN_DRIVER_NAME");
    panvk_ = drv && strcmp(drv, "libvulkan_panfrost.so") == 0;
    reader_ = make_reader(&window_);
    if (!reader_) return false;
    std::thread([this] { link_loop(); }).detach();
    return true;
  }

  ANativeWindow* window() const { return window_; }
  uint32_t width() const { return width_; }
  uint32_t height() const { return height_; }

  // Whether the app shows what is presented now.
  bool showing() {
    std::lock_guard<std::mutex> hold(lock_);
    return link_ >= 0 && showing_ && !retired_;
  }

  // A second's count, for the log: frames sent, and since the start. A present shows the
  // layer again.
  void note_presented() {
    std::lock_guard<std::mutex> hold(lock_);
    ++presented_;
    hidden_ = false;
  }

  // The layer hides until the next present: the screen is the panel link's (a picture the CPU
  // made, which the device holds no texture of). A frame of an earlier present that comes after
  // this is not sent: it would show the layer again.
  void hide() {
    std::lock_guard<std::mutex> hold(lock_);
    if (hidden_) return;
    hidden_ = true;
    if (link_ < 0 || !showing_) return;
    DisplayPacket p = {kDisplayFrame, 0, 0, 0, 0};
    if (send(link_, &p, sizeof p, MSG_NOSIGNAL | MSG_DONTWAIT) != static_cast<ssize_t>(sizeof p))
      shutdown(link_, SHUT_RDWR);
  }

 private:
  // 120 Hz presentation with async release-fence feedback can legitimately keep 5-6 images
  // in flight at once (app/jni/display.c caches up to kBuffers = 16).
  static constexpr int32_t kImages = 8;
  // One ID scheme per link. Android 11 has no AHardwareBuffer_getId.
  using GetId = int (*)(const AHardwareBuffer*, uint64_t*);
  const GetId get_id_ = reinterpret_cast<GetId>(dlsym(RTLD_DEFAULT, "AHardwareBuffer_getId"));

  AImageReader* make_reader(ANativeWindow** window) {
    // On ARM Mali with PanVK over mali_kbase, COMPOSER_OVERLAY selects vendor AFBC/tiled
    // layouts that SurfaceFlinger shows black; linear uncompressed buffers stay zero-copy.
    const uint64_t usage = panvk_
        ? (AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE |
           AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN)
        : (AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY);
    AImageReader* reader = nullptr;
    media_status_t result = AImageReader_newWithUsage(static_cast<int32_t>(width_), static_cast<int32_t>(height_),
                                                      AIMAGE_FORMAT_RGBA_8888, usage, kImages, &reader);
    if (result != AMEDIA_OK || !reader) {
      say_("the display: no image reader (%d)", result);
      return nullptr;
    }
    AImageReader_ImageListener listener = {this, [](void* ctx, AImageReader* source) {
                                             static_cast<DisplayOut*>(ctx)->image_available(source);
                                           }};
    AImageReader_BufferRemovedListener removed = {
        this, [](void* ctx, AImageReader* source, AHardwareBuffer* buffer) {
          static_cast<DisplayOut*>(ctx)->buffer_removed(source, buffer);
        }};
    if (AImageReader_getWindow(reader, window) != AMEDIA_OK || !*window ||
        AImageReader_setImageListener(reader, &listener) != AMEDIA_OK ||
        (!get_id_ && AImageReader_setBufferRemovedListener(reader, &removed) != AMEDIA_OK)) {
      say_("the display: cannot set up the image reader");
      AImageReader_delete(reader);
      return nullptr;
    }
    ANativeWindow_setBuffersDataSpace(*window, ADATASPACE_SRGB);
    return reader;
  }

  // The old images are still acquired. Once the window thread has destroyed its
  // producer, deleting that reader cannot return them to a live swapchain.
  bool replace_reader() {
    ANativeWindow* next_window = nullptr;
    AImageReader* next = make_reader(&next_window);
    if (!next) return false;
    {
      std::lock_guard<std::mutex> hold(lock_);
      next_reader_ = next;
    }
    const bool replaced = rvg_android_replace_native_window(next_window);
    AImageReader* discard = next;
    std::vector<AHardwareBuffer*> drop;
    {
      std::lock_guard<std::mutex> hold(lock_);
      next_reader_ = nullptr;
      if (replaced) {
        discard = reader_;
        reader_ = next;
        memset(held_, 0, sizeof held_);
        held_count_ = 0;  // AImageReader_delete also deletes each acquired image.
        retired_ = false;
      }
      drop = take_fallback_buffers_locked(discard);
    }
    if (!get_id_) AImageReader_setBufferRemovedListener(discard, nullptr);
    release_buffers(drop);
    AImageReader_delete(discard);
    return replaced;
  }

  static double now() {
    return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count();
  }

  void reset_counts_locked(double since) {
    since_ = since;
    frames_ = presented_ = released_ = dropped_ = waited_ = 0;
  }

  static void release_buffers(const std::vector<AHardwareBuffer*>& buffers) {
    for (AHardwareBuffer* b : buffers) AHardwareBuffer_release(b);
  }

  std::vector<AHardwareBuffer*> take_fallback_buffers_locked(AImageReader* source) {
    std::vector<AHardwareBuffer*> drop;
    for (auto it = fallback_ids_.begin(); it != fallback_ids_.end();) {
      if (!source || it->first.first == source) {
        sent_.erase(it->second);
        drop.push_back(it->first.second);
        it = fallback_ids_.erase(it);
      } else {
        ++it;
      }
    }
    return drop;
  }

  void buffer_removed(AImageReader* source, AHardwareBuffer* buffer) {
    AHardwareBuffer* release = nullptr;
    {
      std::lock_guard<std::mutex> hold(lock_);
      auto it = fallback_ids_.find({source, buffer});
      if (it != fallback_ids_.end()) {
        sent_.erase(it->second);
        release = it->first.second;
        fallback_ids_.erase(it);
      }
    }
    if (release) AHardwareBuffer_release(release);
  }

  // Without platform IDs, retain each live buffer until its reader removes it or
  // the link ends. A recycled address must never reuse an ID the app may have cached.
  uint64_t buffer_id_locked(AImageReader* source, AHardwareBuffer* buffer) {
    uint64_t id = 0;
    if (get_id_) return get_id_(buffer, &id) == 0 ? id : 0;
    const auto key = std::make_pair(source, buffer);
    auto it = fallback_ids_.find(key);
    if (it != fallback_ids_.end()) return it->second;
    AHardwareBuffer_acquire(buffer);
    id = next_fallback_id_++;
    if (next_fallback_id_ == 0) next_fallback_id_ = 1;
    fallback_ids_.emplace(key, id);
    return id;
  }

  // The reader's thread: a frame the library presented.
  void image_available(AImageReader* source) {
    static thread_local bool reader_boosted = false;
    if (!reader_boosted) {
      reader_boosted = true;
      setpriority(PRIO_PROCESS, 0, -8);
    }
    char stats_line[256] = {};
    {
      std::lock_guard<std::mutex> send_hold(send_lock_);
      std::unique_lock<std::mutex> hold(lock_);
      if (source == reader_ && held_count_ == kImages) {
        // SurfaceFlinger may still be scanning out the oldest image.
        ++waited_;
        image_released_.wait(hold, [&] { return held_count_ < kImages || retired_ || source != reader_; });
      }
      // The new producer may draw before the replacement call returns. Drain its
      // frames while there is no link. Never acquire from the retired reader.
      if (source != next_reader_ && (source != reader_ || retired_)) return;
      AImage* image = nullptr;
      int fence = -1;
      media_status_t r = AImageReader_acquireNextImageAsync(source, &image, &fence);
      if (r != AMEDIA_OK || !image) {
        if (++failures_ <= 5) say_("the display: no image of a presented frame (%d)", r);
        return;
      }
      // PanVK's acquire fence is not always signalled cleanly across MediaTek SurfaceFlinger;
      // wait here without holding lock_ so release ACKs and presents are never stalled.
      if (panvk_ && fence >= 0) {
        hold.unlock();
        pollfd p = {fence, POLLIN, 0};
        int waited;
        do {
          p.revents = 0;
          waited = poll(&p, 1, 200);
        } while (waited < 0 && errno == EINTR);
        hold.lock();
        if (waited <= 0 || !(p.revents & POLLIN)) {
          if (++failures_ <= 5) say_("the display: PanVK acquire fence did not signal (%d)", waited);
          AImage_deleteAsync(image, fence);
          ++dropped_;
          return;
        }
        close(fence);
        fence = -1;
      }
      AHardwareBuffer* buffer = nullptr;
      if (link_ < 0 || !showing_ || hidden_ || AImage_getHardwareBuffer(image, &buffer) != AMEDIA_OK || !buffer) {
        AImage_deleteAsync(image, fence);
        ++dropped_;
        return;
      }
      const uint64_t id = buffer_id_locked(source, buffer);
      if (!id) {
        // A transient platform error must not mix native and generated IDs.
        if (++failures_ <= 5) say_("the display: cannot get a buffer ID");
        AImage_deleteAsync(image, fence);
        ++dropped_;
        return;
      }
      const int link = link_;
      const bool need_buffer = !sent_.count(id);
      const bool rel_fences = release_fences_;
      const uint32_t seq = ++seq_;
      // Release lock_ across blocking socket I/O so link_loop() can process release ACKs
      // and note_presented() never stalls on socket backpressure. send_lock_ keeps link alive.
      hold.unlock();
      bool ok = true;
      if (need_buffer) {
        AHardwareBuffer_Desc d = {};
        AHardwareBuffer_describe(buffer, &d);
        DisplayPacket p = {kDisplayBuffer, static_cast<uint32_t>(id), static_cast<uint32_t>(id >> 32), d.width,
                           d.height};
        ok = send(link, &p, sizeof p, MSG_NOSIGNAL) == static_cast<ssize_t>(sizeof p) &&
             AHardwareBuffer_sendHandleToUnixSocket(buffer, link) == 0;
      }
      if (ok) {
        DisplayPacket p = {kDisplayFrame, static_cast<uint32_t>(id), static_cast<uint32_t>(id >> 32), seq,
                           (fence >= 0 ? kDisplayAcquireFence : 0u) |
                               (rel_fences ? kDisplayReleaseFences : 0u)};
        iovec iov = {&p, sizeof p};
        msghdr msg = {};
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))] = {};
        if (fence >= 0) {
          msg.msg_control = control;
          msg.msg_controllen = sizeof control;
          cmsghdr* cm = CMSG_FIRSTHDR(&msg);
          cm->cmsg_level = SOL_SOCKET;
          cm->cmsg_type = SCM_RIGHTS;
          cm->cmsg_len = CMSG_LEN(sizeof(int));
          memcpy(CMSG_DATA(cm), &fence, sizeof(int));
        }
        ok = sendmsg(link, &msg, MSG_NOSIGNAL) == static_cast<ssize_t>(sizeof p);
      }
      hold.lock();
      if (!ok) {
        // An IDBF header may have arrived without its handle. Restart the packet stream.
        shutdown(link, SHUT_RDWR);
        AImage_deleteAsync(image, fence);
        ++dropped_;
        return;
      }
      if (fence >= 0) close(fence);
      if (need_buffer && link_ == link) sent_.insert(id);
      held_put_locked(seq, image);
      ++frames_;
      const double t = now();
      if (!since_) since_ = t;
      if (t - since_ >= 1.0) {
        if (verbose_ || dropped_ > 0 || waited_ > 0) {
          snprintf(stats_line, sizeof stats_line,
                   "the display: %u frames to the app in %.2f s (%u presents asked, %u released, %u dropped, %u waits "
                   "for release, %zu held)",
                   frames_, t - since_, presented_, released_, dropped_, waited_, held_count_);
        }
        reset_counts_locked(t);
      }
    }
    if (stats_line[0]) say_("%s", stats_line);
  }

  static void tune_socket(int fd) {
    int buf = 256 * 1024;
    setsockopt(fd, SOL_SOCKET, SO_SNDBUF, &buf, sizeof buf);
    setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &buf, sizeof buf);
  }

  // The relay, for as long as it lives, again and again: the app may come and go.
  void link_loop() {
    pthread_setname_np(pthread_self(), "display-link");
    setpriority(PRIO_PROCESS, 0, -8);
    for (;;) {
      int sv[2];
      if (socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0, sv) != 0) {
        say_("the display: no socket pair (%s)", strerror(errno));
        return;
      }
      tune_socket(sv[0]);
      tune_socket(sv[1]);
      const std::string command = "exec " + relay_ + " " + std::to_string(sv[1]);
      const pid_t pid = fork();
      if (pid == 0) {
        fcntl(sv[1], F_SETFD, 0);
        for (int fd = 3; fd < 1024; ++fd)
          if (fd != sv[1]) close(fd);
        execl("/system/bin/sh", "sh", "-c", command.c_str(), static_cast<char*>(nullptr));
        _exit(127);
      }
      close(sv[1]);
      if (pid < 0) {
        close(sv[0]);
        say_("the display: no relay (%s)", strerror(errno));
        return;
      }
      {
        std::lock_guard<std::mutex> hold(lock_);
        link_ = sv[0];
      }
      for (;;) {
        DisplayPacket p;
        iovec iov = {&p, sizeof p};
        alignas(cmsghdr) char control[CMSG_SPACE(sizeof(int))] = {};
        msghdr msg = {};
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        msg.msg_control = control;
        msg.msg_controllen = sizeof control;
        ssize_t n;
        do n = recvmsg(sv[0], &msg, MSG_CMSG_CLOEXEC);
        while (n < 0 && errno == EINTR);
        int fence = -1;
        size_t descriptors = 0;
        for (cmsghdr* c = n > 0 ? CMSG_FIRSTHDR(&msg) : nullptr; c; c = CMSG_NXTHDR(&msg, c)) {
          if (c->cmsg_level != SOL_SOCKET || c->cmsg_type != SCM_RIGHTS) continue;
          const size_t count = (c->cmsg_len - CMSG_LEN(0)) / sizeof(int);
          descriptors += count;
          for (size_t i = 0; i < count; ++i) {
            int fd;
            memcpy(&fd, CMSG_DATA(c) + i * sizeof(int), sizeof fd);
            if (fence < 0) fence = fd;
            else close(fd);
          }
        }
        const bool received = n == static_cast<ssize_t>(sizeof p) && !(msg.msg_flags & (MSG_TRUNC | MSG_CTRUNC));
        const bool released = received && p.magic == kDisplayReleased;
        const bool with_fence = released && p.b == kDisplayReleaseFence;
        if (!received || (released && p.b && !with_fence) || descriptors != static_cast<size_t>(with_fence)) {
          if (fence >= 0) close(fence);
          if (n > 0) say_("the display: incomplete release packet");
          break;
        }
        AImage* released_img = nullptr;
        const char* showing_msg = nullptr;
        {
          std::lock_guard<std::mutex> hold(lock_);
          if (released) {
            released_img = held_take_locked(p.a);
            if (released_img) {
              image_released_.notify_one();
              ++released_;
            }
          } else if (p.magic == kDisplayShowing) {
            // Older APKs can acknowledge a buffer while SurfaceFlinger still uses it.
            const bool compatible = p.c == kDisplayVersion;
            const bool showing = compatible && p.a != 0;
            if (showing != showing_) {
              showing_msg = showing ? "the display: the app shows it" : "the display: the app has no surface";
            }
            // Losing the layer does not release submitted images. The app can still acknowledge them.
            release_fences_ = compatible && p.b != 0;
            // 重新取得显示层后从首帧开始计时，同一层的重复通知保留当前统计。
            if (showing && !showing_) reset_counts_locked(0);
            showing_ = showing;
          }
        }
        if (released_img) {
          AImage_deleteAsync(released_img, fence);
          fence = -1;
        }
        if (showing_msg) say_("%s", showing_msg);
        if (fence >= 0) close(fence);
      }
      // Wake any producer send and any buffer-release wait before taking send_lock_ and closing the link.
      shutdown(sv[0], SHUT_RDWR);
      bool was_showing = false;
      {
        std::lock_guard<std::mutex> hold(lock_);
        was_showing = showing_;
        showing_ = false;
        retired_ = held_count_ != 0;
        image_released_.notify_all();
      }
      std::vector<AHardwareBuffer*> drop;
      bool retired;
      {
        std::lock_guard<std::mutex> send_hold(send_lock_);
        std::lock_guard<std::mutex> hold(lock_);
        if (was_showing) say_("the display: the app is gone");
        link_ = -1;
        showing_ = false;
        release_fences_ = false;
        sent_.clear();
        drop = take_fallback_buffers_locked(nullptr);
        // Keep unresolved images acquired while this producer still owns the queue.
        retired = retired_ = held_count_ != 0;
        image_released_.notify_all();
      }
      release_buffers(drop);
      close(sv[0]);
      int status = 0;
      pid_t ended;
      do ended = waitpid(pid, &status, 0);
      while (ended < 0 && errno == EINTR);
      // The relay ends with 0 (this end closed) or 3 (the app went); anything else is a relay
      // that cannot run, or run-as refusing the package.
      if (ended < 0) {
        say_("the display: waiting for the relay failed (%s)", strerror(errno));
        return;
      }
      if (!WIFEXITED(status) || (WEXITSTATUS(status) != 0 && WEXITSTATUS(status) != 3)) {
        say_("the display: the relay cannot run (%s: status %#x); frames go the panel link's way", relay_.c_str(),
            status);
        return;
      }
      if (retired && !replace_reader()) {
        say_("the display: cannot replace the retired queue; frames go the panel link's way");
        return;
      }
      std::this_thread::sleep_for(std::chrono::milliseconds(500));
    }
  }

  void held_put_locked(uint32_t seq, AImage* image) {
    if (held_count_ < kImages) {
      held_[held_count_++] = {seq, image};
      return;
    }
    AImage_deleteAsync(image, -1);
  }

  AImage* held_take_locked(uint32_t seq) {
    for (size_t i = 0; i < held_count_; ++i) {
      if (held_[i].seq == seq) {
        AImage* img = held_[i].image;
        held_[i] = held_[--held_count_];
        held_[held_count_] = {};
        return img;
      }
    }
    return nullptr;
  }

  void (*say_)(const char* fmt, ...);
  uint32_t width_ = 0, height_ = 0;
  std::string relay_;
  bool panvk_ = false;
  bool verbose_ = false;
  ANativeWindow* window_ = nullptr;  // initial window, for graphics device creation only

  std::mutex send_lock_;  // serializes socket sends; lock order: send_lock_ -> lock_
  std::mutex lock_;       // all below
  AImageReader* reader_ = nullptr;
  AImageReader* next_reader_ = nullptr;
  std::condition_variable image_released_;
  int link_ = -1;
  bool showing_ = false;
  bool release_fences_ = false;
  bool retired_ = false;
  bool hidden_ = false;  // the app's layer is hidden (hide), until the next present
  std::set<uint64_t> sent_;          // the buffers this link's app knows
  std::map<std::pair<AImageReader*, AHardwareBuffer*>, uint64_t> fallback_ids_;
  uint64_t next_fallback_id_ = 1;
  struct HeldImage {
    uint32_t seq;
    AImage* image;
  };
  HeldImage held_[kImages] = {};  // the frames the app has, by sequence
  size_t held_count_ = 0;
  uint32_t seq_ = 0;
  double since_ = 0;
  uint32_t frames_ = 0, presented_ = 0, released_ = 0, dropped_ = 0, waited_ = 0, failures_ = 0;
};
