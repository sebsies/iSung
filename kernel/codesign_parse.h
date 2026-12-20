// SPDX-License-Identifier: GPL-3.0-or-later

// Bounded Mach-O LC_CODE_SIGNATURE parser used by kernel/codesign.cpp (and directly
// unit-tested by tests/host/codesigntest.cpp without arm64 trap dependencies).
#pragma once

#include <unistd.h>

#include <algorithm>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace idroid::trap::codesign_parse {

inline constexpr uint32_t kMaxSigBytes = 64u * 1024u * 1024u;

inline uint32_t be32(const uint8_t* p) {
  return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | p[3];
}
inline uint32_t le32(const uint8_t* p) {
  uint32_t v;
  memcpy(&v, p, 4);
  return v;
}

// Minimal SHA-256 (FIPS 180-4) for computing CS_OPS_CDHASH from CodeDirectory blobs.
inline void sha256(const uint8_t* data, size_t len, uint8_t out[32]) {
  static constexpr uint32_t kK[64] = {
      0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
      0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
      0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
      0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
      0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
      0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
      0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
      0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
  };
  auto rotr = [](uint32_t x, unsigned n) { return (x >> n) | (x << (32 - n)); };
  uint32_t h[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
                   0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
  auto compress = [&](const uint8_t blk[64]) {
    uint32_t w[64];
    for (int i = 0; i < 16; ++i) w[i] = be32(blk + i * 4);
    for (int i = 16; i < 64; ++i) {
      uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
      uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
      w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }
    uint32_t a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], hh = h[7];
    for (int i = 0; i < 64; ++i) {
      uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      uint32_t ch = (e & f) ^ ((~e) & g);
      uint32_t t1 = hh + S1 + ch + kK[i] + w[i];
      uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
      uint32_t t2 = S0 + maj;
      hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
  };
  size_t off = 0;
  for (; off + 64 <= len; off += 64) compress(data + off);
  uint8_t tail[128] = {};
  size_t rem = len - off;
  if (rem) memcpy(tail, data + off, rem);
  tail[rem] = 0x80;
  size_t total = (rem < 56) ? 64 : 128;
  uint64_t bits = static_cast<uint64_t>(len) * 8;
  for (int i = 0; i < 8; ++i) tail[total - 1 - i] = static_cast<uint8_t>(bits >> (i * 8));
  compress(tail);
  if (total == 128) compress(tail + 64);
  for (int i = 0; i < 8; ++i) {
    out[i * 4 + 0] = static_cast<uint8_t>(h[i] >> 24);
    out[i * 4 + 1] = static_cast<uint8_t>(h[i] >> 16);
    out[i * 4 + 2] = static_cast<uint8_t>(h[i] >> 8);
    out[i * 4 + 3] = static_cast<uint8_t>(h[i]);
  }
}

struct ParsedSig {
  char ident[256];
  char team[64];
  uint64_t slice_offset;
  uint8_t cdhash[20];
  bool has_cdhash;
  uint8_t* superblob;  // CS_SuperBlob (0xfade0cc0) for CS_OPS_BLOB
  uint32_t superblob_len;
  uint8_t* ents;       // XML entitlements blob, with its header
  uint32_t ents_len;
  uint8_t* der;        // DER entitlements blob, with its header
  uint32_t der_len;
};

inline void free_parsed_sig(ParsedSig* s) {
  if (!s) return;
  free(s->superblob);
  free(s->ents);
  free(s->der);
  s->superblob = nullptr;
  s->ents = nullptr;
  s->der = nullptr;
  s->superblob_len = 0;
  s->ents_len = 0;
  s->der_len = 0;
}

inline void copy_bounded_cstr(char* dst, size_t cap, const uint8_t* src, size_t max_len) {
  if (!cap) return;
  size_t n = strnlen(reinterpret_cast<const char*>(src), max_len);
  if (n >= cap) n = cap - 1;
  memcpy(dst, src, n);
  dst[n] = '\0';
}

inline void replace_blob(uint8_t** dst, uint32_t* dst_len, const uint8_t* src, uint32_t len) {
  uint8_t* p = static_cast<uint8_t*>(malloc(len));
  if (!p) return;
  free(*dst);
  *dst = p;
  memcpy(*dst, src, len);
  *dst_len = len;
}

// Reads the signature of a (thin or fat) arm64e Mach-O from `fd`.
inline bool parse_macho_signature(int fd, ParsedSig* s) {
  uint8_t h[32];
  uint64_t base = 0;
  bool ok = false;
  if (pread(fd, h, 32, 0) != 32) return false;
  if (be32(h) == 0xCAFEBABE) {  // fat: pick arm64
    uint32_t n = be32(h + 4);
    bool found_arch = false;
    for (uint32_t i = 0; i < n && i < 8; ++i) {
      uint8_t a[20];
      if (pread(fd, a, 20, 8 + i * 20) != 20) break;
      if (be32(a) == 0x0100000C) {
        base = be32(a + 8);
        found_arch = true;
        if ((be32(a + 4) & 0xff) == 2) break;
      }
    }
    if (!found_arch || pread(fd, h, 32, static_cast<off_t>(base)) != 32) return false;
  }
  if (le32(h) != 0xFEEDFACF) return false;

  s->slice_offset = base;
  uint32_t ncmds = le32(h + 16), sz = le32(h + 20);
  if (sz == 0 || sz > kMaxSigBytes) return false;
  uint8_t* cmds = static_cast<uint8_t*>(malloc(sz));
  if (!cmds) return false;
  if (pread(fd, cmds, sz, static_cast<off_t>(base + 32)) == static_cast<ssize_t>(sz)) {
    for (uint32_t i = 0, off = 0; i < ncmds && off + 8 <= sz; ++i) {
      uint32_t cmd = le32(cmds + off), csz = le32(cmds + off + 4);
      if (csz < 8 || csz > sz - off) break;
      if (cmd == 0x1d && csz >= 16) {  // LC_CODE_SIGNATURE
        uint32_t dataoff = le32(cmds + off + 8), datasize = le32(cmds + off + 12);
        if (datasize >= 12 && datasize <= kMaxSigBytes) {
          uint8_t* blob = static_cast<uint8_t*>(malloc(datasize));
          if (blob &&
              pread(fd, blob, datasize, static_cast<off_t>(base + dataoff)) ==
                  static_cast<ssize_t>(datasize) &&
              be32(blob) == 0xfade0cc0) {
            uint32_t slen = be32(blob + 4);
            if (slen >= 12 && slen <= datasize) replace_blob(&s->superblob, &s->superblob_len, blob, slen);
            uint32_t count = be32(blob + 8);
            uint32_t max_count = (datasize - 12) / 8;
            if (count > max_count) count = max_count;
            bool best_sha256 = false;
            for (uint32_t k = 0; k < count; ++k) {
              uint32_t type = be32(blob + 12 + k * 8), boff = be32(blob + 16 + k * 8);
              if (boff > datasize || datasize - boff < 8) continue;
              const uint8_t* b = blob + boff;
              uint32_t magic = be32(b), blen = be32(b + 4);
              if (blen < 8 || blen > datasize - boff) continue;
              if (magic == 0xfade0c02 && (type == 0 || (type >= 0x1000 && type < 0x1005))) {
                uint8_t htype = blen > 37 ? b[37] : 0;
                if (type == 0) {
                  if (blen >= 24) {
                    uint32_t version = be32(b + 8), ioff = be32(b + 20);
                    if (ioff < blen) copy_bounded_cstr(s->ident, sizeof s->ident, b + ioff, blen - ioff);
                    if (version >= 0x20200 && blen >= 52) {
                      uint32_t toff = be32(b + 48);
                      if (toff && toff < blen) copy_bounded_cstr(s->team, sizeof s->team, b + toff, blen - toff);
                    }
                  }
                  ok = true;
                }
                if (htype == 2 && (!s->has_cdhash || !best_sha256)) {
                  uint8_t digest[32];
                  sha256(b, blen, digest);
                  memcpy(s->cdhash, digest, 20);
                  s->has_cdhash = true;
                  best_sha256 = true;
                }
              } else if (magic == 0xfade7171) {
                replace_blob(&s->ents, &s->ents_len, b, blen);
              } else if (magic == 0xfade7172) {
                replace_blob(&s->der, &s->der_len, b, blen);
              }
            }
          }
          free(blob);
        }
      }
      off += csz;
    }
  }
  free(cmds);
  return ok;
}

namespace detail {

inline void put_be32(uint8_t* dst, uint32_t v) {
  dst[0] = static_cast<uint8_t>(v >> 24);
  dst[1] = static_cast<uint8_t>(v >> 16);
  dst[2] = static_cast<uint8_t>(v >> 8);
  dst[3] = static_cast<uint8_t>(v);
}

inline std::string xml_escape(const std::string& in) {
  std::string out;
  out.reserve(in.size());
  for (char c : in) {
    if (c == '&') out += "&amp;";
    else if (c == '<') out += "&lt;";
    else if (c == '>') out += "&gt;";
    else out.push_back(c);
  }
  return out;
}

inline bool der_read_tlv(const uint8_t* p, const uint8_t* end, uint8_t* tag,
                         const uint8_t** val, size_t* vlen, const uint8_t** next) {
  if (p + 2 > end) return false;
  *tag = *p++;
  uint8_t first = *p++;
  size_t len = 0;
  if ((first & 0x80u) == 0) {
    len = first;
  } else {
    size_t n = first & 0x7fu;
    if (n == 0 || n > 4 || p + n > end) return false;
    for (size_t i = 0; i < n; ++i) len = (len << 8) | *p++;
  }
  if (len > static_cast<size_t>(end - p)) return false;
  *val = p;
  *vlen = len;
  *next = p + len;
  return true;
}

inline std::vector<uint8_t> der_wrap(uint8_t tag, const uint8_t* data, size_t len) {
  std::vector<uint8_t> out;
  out.reserve(len + 6);
  out.push_back(tag);
  if (len < 0x80u) {
    out.push_back(static_cast<uint8_t>(len));
  } else if (len <= 0xffu) {
    out.push_back(0x81u);
    out.push_back(static_cast<uint8_t>(len));
  } else if (len <= 0xffffu) {
    out.push_back(0x82u);
    out.push_back(static_cast<uint8_t>(len >> 8));
    out.push_back(static_cast<uint8_t>(len));
  } else {
    out.push_back(0x84u);
    out.push_back(static_cast<uint8_t>(len >> 24));
    out.push_back(static_cast<uint8_t>(len >> 16));
    out.push_back(static_cast<uint8_t>(len >> 8));
    out.push_back(static_cast<uint8_t>(len));
  }
  out.insert(out.end(), data, data + len);
  return out;
}

inline std::vector<uint8_t> der_string_entry(const std::string& key, const std::string& val) {
  auto k = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(key.data()), key.size());
  auto s = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(val.data()), val.size());
  std::vector<uint8_t> pair;
  pair.reserve(k.size() + s.size());
  pair.insert(pair.end(), k.begin(), k.end());
  pair.insert(pair.end(), s.begin(), s.end());
  return der_wrap(0x30u, pair.data(), pair.size());
}

inline std::vector<uint8_t> der_string_array_entry(const std::string& key,
                                                   const std::string& item) {
  auto k = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(key.data()), key.size());
  auto s = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(item.data()), item.size());
  auto arr = der_wrap(0x30u, s.data(), s.size());
  std::vector<uint8_t> pair;
  pair.reserve(k.size() + arr.size());
  pair.insert(pair.end(), k.begin(), k.end());
  pair.insert(pair.end(), arr.begin(), arr.end());
  return der_wrap(0x30u, pair.data(), pair.size());
}

inline size_t skip_xml_ws(const std::string& xml, size_t pos) {
  while (pos < xml.size() &&
         (xml[pos] == ' ' || xml[pos] == '\t' || xml[pos] == '\n' || xml[pos] == '\r'))
    ++pos;
  return pos;
}

inline bool xml_replace_empty_array(std::string* xml, const char* key, const std::string& elem) {
  const std::string tag = std::string("<key>") + key + "</key>";
  size_t pos = xml->find(tag);
  if (pos == std::string::npos) return false;
  const size_t val_start = skip_xml_ws(*xml, pos + tag.size());
  const std::string replacement =
      "<array>\n\t\t<string>" + xml_escape(elem) + "</string>\n\t</array>";
  if (xml->compare(val_start, 8, "<array/>") == 0) {
    xml->replace(val_start, 8, replacement);
    return true;
  }
  if (xml->compare(val_start, 7, "<array>") == 0) {
    const size_t inner = skip_xml_ws(*xml, val_start + 7);
    if (xml->compare(inner, 8, "</array>") == 0) {
      xml->replace(val_start, (inner + 8) - val_start, replacement);
      return true;
    }
  }
  return false;
}

inline bool xml_replace_empty_string(std::string* xml, const char* key, const char* val) {
  const std::string tag = std::string("<key>") + key + "</key>";
  size_t pos = xml->find(tag);
  if (pos == std::string::npos) return false;
  const size_t val_start = skip_xml_ws(*xml, pos + tag.size());
  const std::string replacement = std::string("<string>") + val + "</string>";
  if (xml->compare(val_start, 9, "<string/>") == 0) {
    xml->replace(val_start, 9, replacement);
    return true;
  }
  if (xml->compare(val_start, 8, "<string>") == 0) {
    const size_t inner = skip_xml_ws(*xml, val_start + 8);
    if (xml->compare(inner, 9, "</string>") == 0) {
      xml->replace(val_start, (inner + 9) - val_start, replacement);
      return true;
    }
  }
  return false;
}

inline void append_utf8(std::string* out, uint32_t cp) {
  if (cp <= 0x7Fu) {
    out->push_back(static_cast<char>(cp));
  } else if (cp <= 0x7FFu) {
    out->push_back(static_cast<char>(0xC0u | (cp >> 6)));
    out->push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
  } else if (cp <= 0xFFFFu) {
    out->push_back(static_cast<char>(0xE0u | (cp >> 12)));
    out->push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
    out->push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
  } else if (cp <= 0x10FFFFu) {
    out->push_back(static_cast<char>(0xF0u | (cp >> 18)));
    out->push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3Fu)));
    out->push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3Fu)));
    out->push_back(static_cast<char>(0x80u | (cp & 0x3Fu)));
  }
}

inline bool xml_unescape_text(const std::string& raw, std::string* out) {
  out->clear();
  out->reserve(raw.size());
  for (size_t i = 0; i < raw.size(); ++i) {
    if (raw[i] != '&') {
      out->push_back(raw[i]);
      continue;
    }
    const size_t semi = raw.find(';', i + 1);
    if (semi == std::string::npos || semi - i > 12) return false;
    const std::string ent = raw.substr(i + 1, semi - (i + 1));
    if (ent == "amp") out->push_back('&');
    else if (ent == "lt") out->push_back('<');
    else if (ent == "gt") out->push_back('>');
    else if (ent == "quot") out->push_back('"');
    else if (ent == "apos") out->push_back('\'');
    else if (ent.size() >= 2 && ent[0] == '#') {
      char* end = nullptr;
      const bool hex = ent.size() >= 3 && (ent[1] == 'x' || ent[1] == 'X');
      const unsigned long cp = strtoul(ent.c_str() + (hex ? 2 : 1), &end, hex ? 16 : 10);
      if (!end || *end != '\0' || cp == 0 || cp > 0x10FFFFu) return false;
      append_utf8(out, static_cast<uint32_t>(cp));
    } else {
      return false;
    }
    i = semi;
  }
  return true;
}

inline void skip_xml_ws_and_comments(const std::string& xml, size_t* pos) {
  while (*pos < xml.size()) {
    *pos = skip_xml_ws(xml, *pos);
    if (xml.compare(*pos, 4, "<!--") == 0) {
      const size_t end = xml.find("-->", *pos + 4);
      if (end == std::string::npos) {
        *pos = xml.size();
        return;
      }
      *pos = end + 3;
      continue;
    }
    break;
  }
}

inline bool xml_read_tag_text(const std::string& xml, size_t* pos, const char* close_tag,
                              std::string* out) {
  const size_t end = xml.find(close_tag, *pos);
  if (end == std::string::npos) return false;
  if (!xml_unescape_text(xml.substr(*pos, end - *pos), out)) return false;
  *pos = end + strlen(close_tag);
  return true;
}

inline std::vector<uint8_t> der_int(int64_t val) {
  uint64_t u = static_cast<uint64_t>(val);
  uint8_t buf[8];
  for (int i = 7; i >= 0; --i) {
    buf[i] = static_cast<uint8_t>(u & 0xFFu);
    u >>= 8;
  }
  size_t start = 0;
  while (start < 7) {
    const bool pos_pad = (buf[start] == 0x00u) && ((buf[start + 1] & 0x80u) == 0);
    const bool neg_pad = (buf[start] == 0xFFu) && ((buf[start + 1] & 0x80u) != 0);
    if (!pos_pad && !neg_pad) break;
    ++start;
  }
  return der_wrap(0x02u, buf + start, 8 - start);
}

inline bool xml_parse_plist_val(const std::string& xml, size_t* pos, unsigned depth,
                                std::vector<uint8_t>* out_tlv) {
  if (depth > 16) return false;
  skip_xml_ws_and_comments(xml, pos);
  if (*pos >= xml.size() || xml[*pos] != '<') return false;

  if (xml.compare(*pos, 9, "<string/>") == 0) {
    *pos += 9;
    *out_tlv = der_wrap(0x0Cu, nullptr, 0);
    return true;
  }
  if (xml.compare(*pos, 8, "<string>") == 0) {
    *pos += 8;
    std::string text;
    if (!xml_read_tag_text(xml, pos, "</string>", &text)) return false;
    *out_tlv = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(text.data()), text.size());
    return true;
  }
  if (xml.compare(*pos, 7, "<true/>") == 0) {
    *pos += 7;
    *out_tlv = {0x01u, 0x01u, 0xFFu};
    return true;
  }
  if (xml.compare(*pos, 8, "<false/>") == 0) {
    *pos += 8;
    *out_tlv = {0x01u, 0x01u, 0x00u};
    return true;
  }
  if (xml.compare(*pos, 9, "<integer>") == 0) {
    *pos += 9;
    std::string text;
    if (!xml_read_tag_text(xml, pos, "</integer>", &text)) return false;
    char* end = nullptr;
    const long long v = strtoll(text.c_str(), &end, 10);
    if (!end || end == text.c_str()) return false;
    while (*end == ' ' || *end == '\t' || *end == '\n' || *end == '\r') ++end;
    if (*end != '\0') return false;
    *out_tlv = der_int(static_cast<int64_t>(v));
    return true;
  }
  if (xml.compare(*pos, 8, "<array/>") == 0) {
    *pos += 8;
    *out_tlv = der_wrap(0x30u, nullptr, 0);
    return true;
  }
  if (xml.compare(*pos, 7, "<array>") == 0) {
    *pos += 7;
    std::vector<uint8_t> body;
    for (;;) {
      skip_xml_ws_and_comments(xml, pos);
      if (xml.compare(*pos, 8, "</array>") == 0) {
        *pos += 8;
        *out_tlv = der_wrap(0x30u, body.data(), body.size());
        return true;
      }
      std::vector<uint8_t> elem;
      if (!xml_parse_plist_val(xml, pos, depth + 1, &elem)) return false;
      body.insert(body.end(), elem.begin(), elem.end());
    }
  }
  if (xml.compare(*pos, 7, "<dict/>") == 0) {
    *pos += 7;
    *out_tlv = der_wrap(0xB0u, nullptr, 0);
    return true;
  }
  if (xml.compare(*pos, 6, "<dict>") == 0) {
    *pos += 6;
    struct DictEntry {
      std::string key;
      std::vector<uint8_t> val;
    };
    std::vector<DictEntry> entries;
    for (;;) {
      skip_xml_ws_and_comments(xml, pos);
      if (xml.compare(*pos, 7, "</dict>") == 0) {
        *pos += 7;
        std::sort(entries.begin(), entries.end(),
                  [](const DictEntry& a, const DictEntry& b) { return a.key < b.key; });
        std::vector<uint8_t> body;
        for (const auto& e : entries) {
          auto k = der_wrap(0x0Cu, reinterpret_cast<const uint8_t*>(e.key.data()), e.key.size());
          std::vector<uint8_t> pair;
          pair.reserve(k.size() + e.val.size());
          pair.insert(pair.end(), k.begin(), k.end());
          pair.insert(pair.end(), e.val.begin(), e.val.end());
          auto ent = der_wrap(0x30u, pair.data(), pair.size());
          body.insert(body.end(), ent.begin(), ent.end());
        }
        *out_tlv = der_wrap(0xB0u, body.data(), body.size());
        return true;
      }
      if (xml.compare(*pos, 5, "<key>") != 0) return false;
      *pos += 5;
      std::string key;
      if (!xml_read_tag_text(xml, pos, "</key>", &key)) return false;
      std::vector<uint8_t> val;
      if (!xml_parse_plist_val(xml, pos, depth + 1, &val)) return false;
      entries.push_back({std::move(key), std::move(val)});
    }
  }
  return false;
}

inline bool xml_plist_to_der_blob(const std::string& xml, std::vector<uint8_t>* out_blob) {
  size_t pos = 0;
  for (;;) {
    skip_xml_ws_and_comments(xml, &pos);
    if (xml.compare(pos, 2, "<?") == 0) {
      const size_t end = xml.find("?>", pos + 2);
      if (end == std::string::npos) return false;
      pos = end + 2;
      continue;
    }
    if (xml.compare(pos, 9, "<!DOCTYPE") == 0) {
      const size_t end = xml.find('>', pos + 9);
      if (end == std::string::npos) return false;
      pos = end + 1;
      continue;
    }
    if (xml.compare(pos, 6, "<plist") == 0) {
      const size_t end = xml.find('>', pos + 6);
      if (end == std::string::npos) return false;
      pos = end + 1;
      continue;
    }
    break;
  }
  std::vector<uint8_t> dict_tlv;
  if (!xml_parse_plist_val(xml, &pos, 0, &dict_tlv) || dict_tlv.empty() || dict_tlv[0] != 0xB0u)
    return false;
  std::vector<uint8_t> app_payload = {0x02u, 0x01u, 0x01u};
  app_payload.insert(app_payload.end(), dict_tlv.begin(), dict_tlv.end());
  auto app_tlv = der_wrap(0x70u, app_payload.data(), app_payload.size());
  out_blob->assign(8 + app_tlv.size(), 0);
  put_be32(out_blob->data(), 0xfade7172u);
  put_be32(out_blob->data() + 4, static_cast<uint32_t>(out_blob->size()));
  memcpy(out_blob->data() + 8, app_tlv.data(), app_tlv.size());
  return true;
}

}  // namespace detail

// Sideloaded / decrypted IPAs often omit CloudKit or app-group entitlements (or carry empty
// arrays), causing apps and Apple Arcade games to abort on launch.
// For third-party apps under /containers/Bundle/Application/, ensure both XML (0xfade7171) and
// DER (0xfade7172) entitlement blobs carry non-empty iCloud.<ident> / CloudKit / Production and
// group.<ident> entries when absent or empty, and synthesize a complete DER blob from the full
// XML entitlements when an app binary carries XML only (so iOS 27 SecTask/cloudd sees every key).
inline bool ensure_app_cloudkit_entitlements(const char* guest_path, ParsedSig* s) {
  if (!guest_path || !s || !s->ident[0]) return false;
  static constexpr const char* kPrivPrefix = "/private/var/containers/Bundle/Application/";
  static constexpr const char* kVarPrefix = "/var/containers/Bundle/Application/";
  if (strncmp(guest_path, kPrivPrefix, strlen(kPrivPrefix)) != 0 &&
      strncmp(guest_path, kVarPrefix, strlen(kVarPrefix)) != 0)
    return false;

  static constexpr const char* kEnvKey = "com.apple.developer.icloud-container-environment";
  static constexpr const char* kContainersKey = "com.apple.developer.icloud-container-identifiers";
  static constexpr const char* kServicesKey = "com.apple.developer.icloud-services";
  static constexpr const char* kGroupsKey = "com.apple.security.application-groups";
  const std::string container = std::string("iCloud.") + s->ident;
  const std::string app_group = std::string("group.") + s->ident;
  bool changed = false;

  // 1. XML entitlements blob (0xfade7171).
  std::string full_xml;
  {
    std::string xml;
    if (s->ents && s->ents_len > 8 && be32(s->ents) == 0xfade7171u) {
      xml.assign(reinterpret_cast<const char*>(s->ents + 8), s->ents_len - 8);
    }
    const bool has_env = xml.find(std::string("<key>") + kEnvKey + "</key>") != std::string::npos;
    const bool has_containers =
        xml.find(std::string("<key>") + kContainersKey + "</key>") != std::string::npos;
    const bool has_services =
        xml.find(std::string("<key>") + kServicesKey + "</key>") != std::string::npos;
    const bool has_groups =
        xml.find(std::string("<key>") + kGroupsKey + "</key>") != std::string::npos;
    bool xml_changed = false;
    if (has_env) xml_changed |= detail::xml_replace_empty_string(&xml, kEnvKey, "Production");
    if (has_containers)
      xml_changed |= detail::xml_replace_empty_array(&xml, kContainersKey, container);
    if (has_services)
      xml_changed |= detail::xml_replace_empty_array(&xml, kServicesKey, "CloudKit");
    if (has_groups)
      xml_changed |= detail::xml_replace_empty_array(&xml, kGroupsKey, app_group);
    if (!has_env || !has_containers || !has_services || !has_groups) {
      std::string insert;
      if (!has_env) {
        insert += "\t<key>";
        insert += kEnvKey;
        insert += "</key>\n\t<string>Production</string>\n";
      }
      if (!has_containers) {
        insert += "\t<key>";
        insert += kContainersKey;
        insert += "</key>\n\t<array>\n\t\t<string>";
        insert += detail::xml_escape(container);
        insert += "</string>\n\t</array>\n";
      }
      if (!has_services) {
        insert += "\t<key>";
        insert += kServicesKey;
        insert += "</key>\n\t<array>\n\t\t<string>CloudKit</string>\n\t</array>\n";
      }
      if (!has_groups) {
        insert += "\t<key>";
        insert += kGroupsKey;
        insert += "</key>\n\t<array>\n\t\t<string>";
        insert += detail::xml_escape(app_group);
        insert += "</string>\n\t</array>\n";
      }
      size_t pos = xml.rfind("</dict>");
      if (pos != std::string::npos) {
        xml.insert(pos, insert);
      } else {
        xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
              "<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" "
              "\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n"
              "<plist version=\"1.0\">\n<dict>\n" +
              insert + "</dict>\n</plist>\n";
      }
      xml_changed = true;
    }
    full_xml = xml;
    if (xml_changed) {
      std::vector<uint8_t> blob(8 + xml.size());
      detail::put_be32(blob.data(), 0xfade7171u);
      detail::put_be32(blob.data() + 4, static_cast<uint32_t>(blob.size()));
      memcpy(blob.data() + 8, xml.data(), xml.size());
      replace_blob(&s->ents, &s->ents_len, blob.data(), static_cast<uint32_t>(blob.size()));
      changed = true;
    }
  }

  // 2. DER entitlements blob (0xfade7172).
  if (s->der && s->der_len > 8 && be32(s->der) == 0xfade7172u) {
    struct Entry {
      std::string key;
      std::vector<uint8_t> tlv;
    };
    std::vector<Entry> entries;
    bool has_env = false;
    bool has_containers = false;
    bool has_services = false;
    bool has_groups = false;
    bool der_ok = true;

    const uint8_t* p = s->der + 8;
    const uint8_t* end = s->der + s->der_len;
    uint8_t app_tag = 0;
    const uint8_t *app_val = nullptr, *app_next = nullptr;
    size_t app_len = 0;
    if (detail::der_read_tlv(p, end, &app_tag, &app_val, &app_len, &app_next) &&
        app_tag == 0x70u) {
      const uint8_t* bp = app_val;
      const uint8_t* bend = app_val + app_len;
      uint8_t ver_tag = 0, dict_tag = 0;
      const uint8_t *ver_val = nullptr, *ver_next = nullptr;
      const uint8_t *dict_val = nullptr, *dict_next = nullptr;
      size_t ver_len = 0, dict_len = 0;
      if (detail::der_read_tlv(bp, bend, &ver_tag, &ver_val, &ver_len, &ver_next) &&
          ver_tag == 0x02u &&
          detail::der_read_tlv(ver_next, bend, &dict_tag, &dict_val, &dict_len, &dict_next) &&
          dict_tag == 0xB0u) {
        const uint8_t* ep = dict_val;
        const uint8_t* eend = dict_val + dict_len;
        while (ep < eend) {
          uint8_t etag = 0, ktag = 0;
          const uint8_t *eval = nullptr, *enext = nullptr;
          const uint8_t *kval = nullptr, *knext = nullptr;
          size_t elen = 0, klen = 0;
          if (!detail::der_read_tlv(ep, eend, &etag, &eval, &elen, &enext) || etag != 0x30u ||
              !detail::der_read_tlv(eval, eval + elen, &ktag, &kval, &klen, &knext) ||
              ktag != 0x0Cu) {
            der_ok = false;
            break;
          }
          std::string key(reinterpret_cast<const char*>(kval), klen);
          bool skip_empty = false;
          if (key == kEnvKey || key == kContainersKey || key == kServicesKey ||
              key == kGroupsKey) {
            uint8_t vtag = 0;
            const uint8_t *vval = nullptr, *vnext = nullptr;
            size_t vlen = 0;
            const bool v_ok = detail::der_read_tlv(knext, eval + elen, &vtag, &vval, &vlen, &vnext);
            if (key == kEnvKey) {
              if (v_ok && vtag == 0x0Cu && vlen == 0) skip_empty = true;
              else has_env = true;
            } else if (key == kContainersKey) {
              if (v_ok && vtag == 0x30u && vlen == 0) skip_empty = true;
              else has_containers = true;
            } else if (key == kServicesKey) {
              if (v_ok && vtag == 0x30u && vlen == 0) skip_empty = true;
              else has_services = true;
            } else {
              if (v_ok && vtag == 0x30u && vlen == 0) skip_empty = true;
              else has_groups = true;
            }
          }
          if (!skip_empty) entries.push_back({std::move(key), std::vector<uint8_t>(ep, enext)});
          ep = enext;
        }
      } else {
        der_ok = false;
      }
    } else {
      der_ok = false;
    }

    if (der_ok && (!has_env || !has_containers || !has_services || !has_groups)) {
      if (!has_env) {
        entries.push_back({kEnvKey, detail::der_string_entry(kEnvKey, "Production")});
      }
      if (!has_containers) {
        entries.push_back(
            {kContainersKey, detail::der_string_array_entry(kContainersKey, container)});
      }
      if (!has_services) {
        entries.push_back({kServicesKey, detail::der_string_array_entry(kServicesKey, "CloudKit")});
      }
      if (!has_groups) {
        entries.push_back({kGroupsKey, detail::der_string_array_entry(kGroupsKey, app_group)});
      }
      std::sort(entries.begin(), entries.end(),
                [](const Entry& a, const Entry& b) { return a.key < b.key; });
      std::vector<uint8_t> dict_payload;
      for (const auto& e : entries) dict_payload.insert(dict_payload.end(), e.tlv.begin(), e.tlv.end());
      auto dict_tlv = detail::der_wrap(0xB0u, dict_payload.data(), dict_payload.size());
      std::vector<uint8_t> app_payload = {0x02u, 0x01u, 0x01u};
      app_payload.insert(app_payload.end(), dict_tlv.begin(), dict_tlv.end());
      auto app_tlv = detail::der_wrap(0x70u, app_payload.data(), app_payload.size());
      std::vector<uint8_t> blob(8 + app_tlv.size());
      detail::put_be32(blob.data(), 0xfade7172u);
      detail::put_be32(blob.data() + 4, static_cast<uint32_t>(blob.size()));
      memcpy(blob.data() + 8, app_tlv.data(), app_tlv.size());
      replace_blob(&s->der, &s->der_len, blob.data(), static_cast<uint32_t>(blob.size()));
      changed = true;
    }
  } else if (!s->der && !full_xml.empty()) {
    // XML-only binary: synthesize a complete DER blob containing every XML entitlement key so
    // iOS 27 SecTaskCopyValueForEntitlement / cloudd see all original and injected entries.
    std::vector<uint8_t> der_blob;
    if (detail::xml_plist_to_der_blob(full_xml, &der_blob)) {
      replace_blob(&s->der, &s->der_len, der_blob.data(), static_cast<uint32_t>(der_blob.size()));
      changed = true;
    }
  }
  return changed;
}

}  // namespace idroid::trap::codesign_parse
