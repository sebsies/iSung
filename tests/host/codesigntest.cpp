// SPDX-License-Identifier: GPL-3.0-or-later

// Host unit tests for kernel/codesign_parse.h: validates thin and fat arm64e
// Mach-O signature parsing, bounded string extraction, malformed SuperBlob/load-command
// bounds, and duplicate-slot ownership cleanup.
//   scripts/test-host.sh
#include <sys/syscall.h>
#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>

#include "../../kernel/codesign_parse.h"

namespace cp = idroid::trap::codesign_parse;

static int failures;

static void check(bool ok, const char* what) {
  printf("%s %s\n", ok ? "ok" : "FAIL", what);
  if (!ok) ++failures;
}

static void put_be32(std::vector<uint8_t>& buf, size_t off, uint32_t v) {
  buf[off + 0] = static_cast<uint8_t>(v >> 24);
  buf[off + 1] = static_cast<uint8_t>(v >> 16);
  buf[off + 2] = static_cast<uint8_t>(v >> 8);
  buf[off + 3] = static_cast<uint8_t>(v);
}

static void put_le32(std::vector<uint8_t>& buf, size_t off, uint32_t v) {
  memcpy(buf.data() + off, &v, 4);
}

static int make_memfd(const std::vector<uint8_t>& bytes) {
  int fd = static_cast<int>(syscall(SYS_memfd_create, "codesigntest", 1 /* MFD_CLOEXEC */));
  if (fd < 0) return -1;
  size_t off = 0;
  while (off < bytes.size()) {
    ssize_t w = write(fd, bytes.data() + off, bytes.size() - off);
    if (w <= 0) {
      close(fd);
      return -1;
    }
    off += static_cast<size_t>(w);
  }
  return fd;
}

static std::vector<uint8_t> build_codedir(uint32_t version, uint8_t hash_type, const char* ident,
                                          bool nul_ident, const char* team, bool nul_team) {
  const size_t ilen = ident ? strlen(ident) + (nul_ident ? 1 : 0) : 0;
  const size_t tlen = team ? strlen(team) + (nul_team ? 1 : 0) : 0;
  const size_t hdr = 56;
  std::vector<uint8_t> cd(hdr + ilen + tlen, 0);
  put_be32(cd, 0, 0xfade0c02);
  put_be32(cd, 4, static_cast<uint32_t>(cd.size()));
  put_be32(cd, 8, version);
  cd[37] = hash_type;
  uint32_t cursor = hdr;
  if (ident) {
    put_be32(cd, 20, cursor);
    memcpy(cd.data() + cursor, ident, strlen(ident));
    cursor += static_cast<uint32_t>(ilen);
  }
  if (team && version >= 0x20200) {
    put_be32(cd, 48, cursor);
    memcpy(cd.data() + cursor, team, strlen(team));
  }
  return cd;
}

static std::vector<uint8_t> build_blob(uint32_t magic, const char* payload, size_t plen) {
  std::vector<uint8_t> b(8 + plen, 0);
  put_be32(b, 0, magic);
  put_be32(b, 4, static_cast<uint32_t>(b.size()));
  if (plen) memcpy(b.data() + 8, payload, plen);
  return b;
}

struct SuperSlot {
  uint32_t type;
  std::vector<uint8_t> data;
};

static std::vector<uint8_t> build_superblob(const std::vector<SuperSlot>& slots,
                                            uint32_t override_count = 0,
                                            uint32_t extra_trailing = 0) {
  const size_t idx_size = 12 + slots.size() * 8;
  size_t total = idx_size;
  for (const auto& sl : slots) total += sl.data.size();
  std::vector<uint8_t> sb(total + extra_trailing, 0);
  put_be32(sb, 0, 0xfade0cc0);
  put_be32(sb, 4, static_cast<uint32_t>(total));
  put_be32(sb, 8, override_count ? override_count : static_cast<uint32_t>(slots.size()));
  size_t off = idx_size;
  for (size_t i = 0; i < slots.size(); ++i) {
    put_be32(sb, 12 + i * 8, slots[i].type);
    put_be32(sb, 12 + i * 8 + 4, static_cast<uint32_t>(off));
    memcpy(sb.data() + off, slots[i].data.data(), slots[i].data.size());
    off += slots[i].data.size();
  }
  return sb;
}

static std::vector<uint8_t> build_thin_macho(const std::vector<uint8_t>& superblob,
                                             uint32_t cmd_csz = 16) {
  const size_t cmds_off = 32;
  const size_t sig_off = 256;
  std::vector<uint8_t> img(sig_off + superblob.size(), 0);
  put_le32(img, 0, 0xFEEDFACF);
  put_le32(img, 16, 1);
  put_le32(img, 20, 16);
  put_le32(img, cmds_off + 0, 0x1d);
  put_le32(img, cmds_off + 4, cmd_csz);
  put_le32(img, cmds_off + 8, static_cast<uint32_t>(sig_off));
  put_le32(img, cmds_off + 12, static_cast<uint32_t>(superblob.size()));
  memcpy(img.data() + sig_off, superblob.data(), superblob.size());
  return img;
}

int main() {
  // 1. Valid thin Mach-O with SHA-256 CodeDirectory, XML ents, DER ents.
  {
    auto cd = build_codedir(0x20400, 2, "com.example.test", true, "TEAMID1234", true);
    const char* xml = "<plist><dict><key>get-task-allow</key><true/></dict></plist>";
    const char* der = "DERDATA";
    auto sb = build_superblob({
        {0, cd},
        {5, build_blob(0xfade7171, xml, strlen(xml))},
        {7, build_blob(0xfade7172, der, strlen(der))},
    });
    auto img = build_thin_macho(sb);
    int fd = make_memfd(img);
    check(fd >= 0, "create thin memfd");
    cp::ParsedSig sig{};
    check(cp::parse_macho_signature(fd, &sig), "valid thin signature parses");
    close(fd);
    uint8_t want_sha[32];
    cp::sha256(cd.data(), cd.size(), want_sha);
    check(strcmp(sig.ident, "com.example.test") == 0, "thin ident matches");
    check(strcmp(sig.team, "TEAMID1234") == 0, "thin team matches");
    check(sig.has_cdhash && memcmp(sig.cdhash, want_sha, 20) == 0, "thin cdhash matches SHA-256");
    check(sig.superblob_len == sb.size() && sig.ents_len == 8 + strlen(xml) &&
              sig.der_len == 8 + strlen(der),
          "thin superblob/ents/der lengths match");
    cp::free_parsed_sig(&sig);
  }

  // 2. Fat Mach-O selecting arm64e slice.
  {
    auto cd = build_codedir(0x20400, 2, "com.example.fat", true, "FATTEAM99", true);
    auto sb = build_superblob({{0, cd}});
    auto slice = build_thin_macho(sb);
    const size_t slice1_off = 0x2000;
    const size_t slice2_off = 0x4000;
    std::vector<uint8_t> fat(slice2_off + slice.size(), 0);
    put_be32(fat, 0, 0xCAFEBABE);
    put_be32(fat, 4, 2);
    // Arch 0: arm64 (subtype 0)
    put_be32(fat, 8 + 0, 0x0100000C);
    put_be32(fat, 8 + 4, 0);
    put_be32(fat, 8 + 8, static_cast<uint32_t>(slice1_off));
    // Arch 1: arm64e (subtype 2)
    put_be32(fat, 28 + 0, 0x0100000C);
    put_be32(fat, 28 + 4, 0x80000002u);
    put_be32(fat, 28 + 8, static_cast<uint32_t>(slice2_off));
    memcpy(fat.data() + slice2_off, slice.data(), slice.size());
    int fd = make_memfd(fat);
    cp::ParsedSig sig{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig), "fat Mach-O arm64e slice parses");
    if (fd >= 0) close(fd);
    check(sig.slice_offset == slice2_off && strcmp(sig.ident, "com.example.fat") == 0 &&
              strcmp(sig.team, "FATTEAM99") == 0,
          "fat Mach-O selected arm64e slice");
    cp::free_parsed_sig(&sig);
  }

  // 3. SuperBlob huge count + wraparound offsets/lengths do not crash or read OOB.
  {
    std::vector<uint8_t> bad_slot1(8, 0);
    put_be32(bad_slot1, 0, 0xfade7171);
    put_be32(bad_slot1, 4, 0xFFFFFFFCu);  // uint32 overflow trap in old boff + blen
    auto sb = build_superblob({{5, bad_slot1}}, 0x100000u);
    // Corrupt slot 0 offset to 0xFFFFFFFC and keep another bad blob.
    std::vector<uint8_t> raw_sb(64, 0);
    put_be32(raw_sb, 0, 0xfade0cc0);
    put_be32(raw_sb, 4, 64);
    put_be32(raw_sb, 8, 0x100000u);
    put_be32(raw_sb, 12, 0);
    put_be32(raw_sb, 16, 0xFFFFFFFCu);
    put_be32(raw_sb, 20, 5);
    put_be32(raw_sb, 24, 32);
    put_be32(raw_sb, 32, 0xfade7171);
    put_be32(raw_sb, 36, 0xFFFFFFFCu);
    auto img = build_thin_macho(raw_sb);
    int fd = make_memfd(img);
    cp::ParsedSig sig{};
    check(fd >= 0 && !cp::parse_macho_signature(fd, &sig),
          "huge count + uint32 wraparound safely rejected without OOB");
    if (fd >= 0) close(fd);
    check(sig.ents == nullptr && !sig.has_cdhash, "malformed slots produced no allocations");
    cp::free_parsed_sig(&sig);
    (void)sb;
  }

  // 4. Truncated CodeDirectory (blen = 12) + unterminated ident/team bounded to blob end.
  {
    std::vector<uint8_t> tiny_cd(12, 0);
    put_be32(tiny_cd, 0, 0xfade0c02);
    put_be32(tiny_cd, 4, 12);
    put_be32(tiny_cd, 8, 0x20400);
    auto sb_tiny = build_superblob({{0, tiny_cd}});
    int fd = make_memfd(build_thin_macho(sb_tiny));
    cp::ParsedSig sig{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig),
          "truncated CodeDirectory handled safely");
    if (fd >= 0) close(fd);
    check(sig.ident[0] == '\0' && sig.team[0] == '\0', "truncated CodeDirectory leaves strings empty");
    cp::free_parsed_sig(&sig);

    auto unterminated = build_codedir(0x20400, 2, "AB", false, "XY", false);
    // Keep last two bytes non-NUL right at blob boundary; trailing padding differs from cd size.
    std::vector<uint8_t> guard_tail(16, 'Z');
    auto sb_unterm = build_superblob({{0, unterminated}}, 0, static_cast<uint32_t>(guard_tail.size()));
    memcpy(sb_unterm.data() + sb_unterm.size() - guard_tail.size(), guard_tail.data(),
           guard_tail.size());
    fd = make_memfd(build_thin_macho(sb_unterm));
    cp::ParsedSig sig2{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig2),
          "unterminated ident/team within blob parses");
    if (fd >= 0) close(fd);
    check(strcmp(sig2.ident, "ABXY") == 0 && strcmp(sig2.team, "XY") == 0,
          "unterminated ident/team terminated cleanly at blob boundary without reading trailing Zs");
    check(strchr(sig2.team, 'Z') == nullptr && strchr(sig2.ident, 'Z') == nullptr,
          "bounded copy stops strictly at blen");
    cp::free_parsed_sig(&sig2);
  }

  // 5. Load command infinite-spin guard (csz == 0), truncated cmd (csz == 12), and duplicate slots.
  {
    auto img0 = build_thin_macho(build_superblob({{5, build_blob(0xfade7171, "A", 1)}}), 0);
    int fd = make_memfd(img0);
    cp::ParsedSig sig0{};
    check(fd >= 0 && !cp::parse_macho_signature(fd, &sig0) && sig0.ents == nullptr &&
              sig0.superblob == nullptr,
          "csz=0 exits cleanly without parsing signature or spinning");
    if (fd >= 0) close(fd);
    cp::free_parsed_sig(&sig0);

    auto img_short = build_thin_macho(build_superblob({{5, build_blob(0xfade7171, "A", 1)}}), 12);
    fd = make_memfd(img_short);
    cp::ParsedSig sig_short{};
    check(fd >= 0 && !cp::parse_macho_signature(fd, &sig_short) && sig_short.ents == nullptr,
          "truncated LC_CODE_SIGNATURE (csz=12) safely skipped");
    if (fd >= 0) close(fd);
    cp::free_parsed_sig(&sig_short);

    auto cd = build_codedir(0x20400, 2, "dup.id", true, nullptr, false);
    auto sb_dup = build_superblob({
        {0, cd},
        {5, build_blob(0xfade7171, "FIRST", 5)},
        {5, build_blob(0xfade7171, "SECOND", 6)},
        {7, build_blob(0xfade7172, "D1", 2)},
        {7, build_blob(0xfade7172, "D22", 3)},
    });
    fd = make_memfd(build_thin_macho(sb_dup));
    cp::ParsedSig sig_dup{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig_dup), "duplicate slots parse");
    if (fd >= 0) close(fd);
    check(sig_dup.ents_len == 14 && memcmp(sig_dup.ents + 8, "SECOND", 6) == 0 &&
              sig_dup.der_len == 11 && memcmp(sig_dup.der + 8, "D22", 3) == 0,
          "duplicate slots replace cleanly without leak");
    cp::free_parsed_sig(&sig_dup);
  }

  // 6. CloudKit entitlement augmentation for installed third-party apps.
  {
    const char* xml_in =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        "<plist version=\"1.0\">\n<dict>\n"
        "\t<key>application-identifier</key>\n\t<string>IDROIDAPPS.com.triband.whatthecar</string>\n"
        "\t<key>keychain-access-groups</key>\n\t<array>\n\t\t<string>IDROIDAPPS.com.triband.whatthecar</string>\n\t</array>\n"
        "</dict>\n</plist>\n";
    // Build valid CoreEntitlements DER with two existing keys: application-identifier and keychain-access-groups.
    auto e1 = cp::detail::der_string_array_entry("application-identifier", "IDROIDAPPS.com.triband.whatthecar");
    auto e2 = cp::detail::der_string_array_entry("keychain-access-groups", "IDROIDAPPS.com.triband.whatthecar");
    std::vector<uint8_t> dpay;
    dpay.insert(dpay.end(), e1.begin(), e1.end());
    dpay.insert(dpay.end(), e2.begin(), e2.end());
    auto ddict = cp::detail::der_wrap(0xB0u, dpay.data(), dpay.size());
    std::vector<uint8_t> apay = {0x02u, 0x01u, 0x01u};
    apay.insert(apay.end(), ddict.begin(), ddict.end());
    auto der_in = cp::detail::der_wrap(0x70u, apay.data(), apay.size());

    auto cd = build_codedir(0x20400, 2, "com.triband.whatthecar", true, "IDROIDAPPS", true);
    auto sb = build_superblob({
        {0, cd},
        {5, build_blob(0xfade7171, xml_in, strlen(xml_in))},
        {7, build_blob(0xfade7172, reinterpret_cast<const char*>(der_in.data()), der_in.size())},
    });
    int fd = make_memfd(build_thin_macho(sb));
    cp::ParsedSig sig{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig), "third-party app signature parses");
    if (fd >= 0) close(fd);

    // System binary must not be augmented.
    cp::ensure_app_cloudkit_entitlements("/usr/bin/foo", &sig);
    std::string xml_sys(reinterpret_cast<const char*>(sig.ents + 8), sig.ents_len - 8);
    check(xml_sys.find("icloud-container-identifiers") == std::string::npos,
          "system binary does not receive synthesized CloudKit entitlements");

    // Third-party app receives both XML and sorted DER CloudKit entries while keeping existing keys.
    cp::ensure_app_cloudkit_entitlements(
        "/private/var/containers/Bundle/Application/UUID/WHATTHECAR.app/WHATTHECAR", &sig);
    std::string xml_out(reinterpret_cast<const char*>(sig.ents + 8), sig.ents_len - 8);
    check(xml_out.find("<string>iCloud.com.triband.whatthecar</string>") != std::string::npos &&
              xml_out.find("<string>CloudKit</string>") != std::string::npos &&
              xml_out.find("<key>application-identifier</key>") != std::string::npos,
          "XML entitlements include synthesized CloudKit container and preserve existing keys");

    // Verify DER structure and strict alphabetical key ordering.
    std::vector<std::string> der_keys;
    uint8_t atag = 0, vtag = 0, dtag = 0;
    const uint8_t *aval = nullptr, *anext = nullptr, *vval = nullptr, *vnext = nullptr,
                  *dval = nullptr, *dnext = nullptr;
    size_t alen = 0, vlen = 0, dlen = 0;
    bool der_valid =
        sig.der && sig.der_len > 8 && cp::be32(sig.der) == 0xfade7172u &&
        cp::be32(sig.der + 4) == sig.der_len &&
        cp::detail::der_read_tlv(sig.der + 8, sig.der + sig.der_len, &atag, &aval, &alen, &anext) &&
        atag == 0x70u &&
        cp::detail::der_read_tlv(aval, aval + alen, &vtag, &vval, &vlen, &vnext) &&
        vtag == 0x02u &&
        cp::detail::der_read_tlv(vnext, aval + alen, &dtag, &dval, &dlen, &dnext) &&
        dtag == 0xB0u;
    if (der_valid) {
      const uint8_t* ep = dval;
      const uint8_t* eend = dval + dlen;
      while (ep < eend) {
        uint8_t etag = 0, ktag = 0;
        const uint8_t *eval = nullptr, *enext = nullptr, *kval = nullptr, *knext = nullptr;
        size_t elen = 0, klen = 0;
        if (!cp::detail::der_read_tlv(ep, eend, &etag, &eval, &elen, &enext) || etag != 0x30u ||
            !cp::detail::der_read_tlv(eval, eval + elen, &ktag, &kval, &klen, &knext) ||
            ktag != 0x0Cu) {
          der_valid = false;
          break;
        }
        der_keys.emplace_back(reinterpret_cast<const char*>(kval), klen);
        ep = enext;
      }
    }
    check(der_valid && der_keys.size() == 6 &&
              der_keys[0] == "application-identifier" &&
              der_keys[1] == "com.apple.developer.icloud-container-environment" &&
              der_keys[2] == "com.apple.developer.icloud-container-identifiers" &&
              der_keys[3] == "com.apple.developer.icloud-services" &&
              der_keys[4] == "com.apple.security.application-groups" &&
              der_keys[5] == "keychain-access-groups",
          "DER entitlements contain sorted keys including CloudKit and app-group entries");
    cp::free_parsed_sig(&sig);

    auto collect_der_keys = [](const uint8_t* der, uint32_t der_len,
                               std::vector<std::string>* out) -> bool {
      out->clear();
      if (!der || der_len <= 8 || cp::be32(der) != 0xfade7172u ||
          cp::be32(der + 4) != der_len)
        return false;
      uint8_t atag = 0, vtag = 0, dtag = 0;
      const uint8_t *aval = nullptr, *anext = nullptr, *vval = nullptr, *vnext = nullptr,
                    *dval = nullptr, *dnext = nullptr;
      size_t alen = 0, vlen = 0, dlen = 0;
      if (!cp::detail::der_read_tlv(der + 8, der + der_len, &atag, &aval, &alen, &anext) ||
          atag != 0x70u ||
          !cp::detail::der_read_tlv(aval, aval + alen, &vtag, &vval, &vlen, &vnext) ||
          vtag != 0x02u ||
          !cp::detail::der_read_tlv(vnext, aval + alen, &dtag, &dval, &dlen, &dnext) ||
          dtag != 0xB0u)
        return false;
      const uint8_t* ep = dval;
      const uint8_t* eend = dval + dlen;
      while (ep < eend) {
        uint8_t etag = 0, ktag = 0;
        const uint8_t *eval = nullptr, *enext = nullptr, *kval = nullptr, *knext = nullptr;
        size_t elen = 0, klen = 0;
        if (!cp::detail::der_read_tlv(ep, eend, &etag, &eval, &elen, &enext) || etag != 0x30u ||
            !cp::detail::der_read_tlv(eval, eval + elen, &ktag, &kval, &klen, &knext) ||
            ktag != 0x0Cu)
          return false;
        out->emplace_back(reinterpret_cast<const char*>(kval), klen);
        ep = enext;
      }
      return true;
    };

    // XML-only binary (no DER slot) must synthesize a COMPLETE DER blob carrying every XML key.
    auto sb_xml_only = build_superblob({
        {0, cd},
        {5, build_blob(0xfade7171, xml_in, strlen(xml_in))},
    });
    fd = make_memfd(build_thin_macho(sb_xml_only));
    cp::ParsedSig sig_xo{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig_xo), "XML-only app signature parses");
    if (fd >= 0) close(fd);
    cp::ensure_app_cloudkit_entitlements(
        "/private/var/containers/Bundle/Application/UUID/WHATTHECAR.app/WHATTHECAR", &sig_xo);
    std::string xo_out(reinterpret_cast<const char*>(sig_xo.ents + 8), sig_xo.ents_len - 8);
    std::vector<std::string> xo_der_keys;
    check(collect_der_keys(sig_xo.der, sig_xo.der_len, &xo_der_keys) && xo_der_keys.size() == 6 &&
              xo_der_keys[0] == "application-identifier" &&
              xo_der_keys[1] == "com.apple.developer.icloud-container-environment" &&
              xo_der_keys[2] == "com.apple.developer.icloud-container-identifiers" &&
              xo_der_keys[3] == "com.apple.developer.icloud-services" &&
              xo_der_keys[4] == "com.apple.security.application-groups" &&
              xo_der_keys[5] == "keychain-access-groups" &&
              xo_out.find("<string>iCloud.com.triband.whatthecar</string>") != std::string::npos &&
              xo_out.find("<string>group.com.triband.whatthecar</string>") != std::string::npos,
          "XML-only app synthesizes complete sorted DER preserving all XML keys plus CloudKit/group");
    cp::free_parsed_sig(&sig_xo);

    // XML-only binary carrying EMPTY CloudKit keys must have them populated in XML and DER.
    const char* xml_empty =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        "<plist version=\"1.0\"><dict>\n"
        "\t<key>com.apple.developer.icloud-container-identifiers</key><array/>\n"
        "\t<key>com.apple.developer.icloud-services</key><array></array>\n"
        "\t<key>com.apple.developer.icloud-container-environment</key><string/>\n"
        "\t<key>get-task-allow</key><true/>\n"
        "</dict></plist>\n";
    auto sb_empty = build_superblob({
        {0, cd},
        {5, build_blob(0xfade7171, xml_empty, strlen(xml_empty))},
    });
    fd = make_memfd(build_thin_macho(sb_empty));
    cp::ParsedSig sig_empty{};
    check(fd >= 0 && cp::parse_macho_signature(fd, &sig_empty), "empty CloudKit app parses");
    if (fd >= 0) close(fd);
    check(cp::ensure_app_cloudkit_entitlements(
              "/private/var/containers/Bundle/Application/UUID/WHATTHECAR.app/WHATTHECAR",
              &sig_empty),
          "empty CloudKit arrays/string trigger injection");
    std::string emp_out(reinterpret_cast<const char*>(sig_empty.ents + 8), sig_empty.ents_len - 8);
    std::vector<std::string> emp_der_keys;
    check(collect_der_keys(sig_empty.der, sig_empty.der_len, &emp_der_keys) &&
              emp_der_keys.size() == 5 &&
              emp_der_keys[0] == "com.apple.developer.icloud-container-environment" &&
              emp_der_keys[1] == "com.apple.developer.icloud-container-identifiers" &&
              emp_der_keys[2] == "com.apple.developer.icloud-services" &&
              emp_der_keys[3] == "com.apple.security.application-groups" &&
              emp_der_keys[4] == "get-task-allow" &&
              emp_out.find("<string>iCloud.com.triband.whatthecar</string>") != std::string::npos &&
              emp_out.find("<string>CloudKit</string>") != std::string::npos &&
              emp_out.find("<string>Production</string>") != std::string::npos &&
              emp_out.find("<string>group.com.triband.whatthecar</string>") != std::string::npos &&
              emp_out.find("<array/>") == std::string::npos &&
              emp_out.find("<string/>") == std::string::npos,
          "empty CloudKit arrays/string are filled and synthesized into complete DER");
    cp::free_parsed_sig(&sig_empty);
  }

  printf("codesigntest: %s\n", failures == 0 ? "PASS" : "FAIL");
  return failures == 0 ? 0 : 1;
}
