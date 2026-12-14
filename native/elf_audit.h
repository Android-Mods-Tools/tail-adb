// SPDX-License-Identifier: MIT
#ifndef TAILADB_ELF_AUDIT_H
#define TAILADB_ELF_AUDIT_H

#include <errno.h>
#include <fcntl.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

enum tailadb_elf_audit_status {
  TAILADB_ELF_AUDIT_OK,
  TAILADB_ELF_AUDIT_READ_FAILED,
  TAILADB_ELF_AUDIT_UNSUPPORTED_SDK,
  TAILADB_ELF_AUDIT_INVALID_ELF,
  TAILADB_ELF_AUDIT_MISSING_NEEDED,
  TAILADB_ELF_AUDIT_MISSING_AUTH_SYMBOL,
  TAILADB_ELF_AUDIT_UNKNOWN_AUTH_SYMBOL,
  TAILADB_ELF_AUDIT_UNSAFE_WEAK_SYMBOL,
};

struct tailadb_elf_audit_result {
  const char *policy_abi;
};

enum {
  TAILADB_ELF_ADBD_LIMIT = 20 * 1024 * 1024,
  TAILADB_ELF_AUTH_LIMIT = 8 * 1024 * 1024,
  TAILADB_ELF_MAX_SECTIONS = 4096,
  TAILADB_ELF_MAX_SYMBOLS = 262144,
  TAILADB_ELF_MAX_DYNAMIC = 4096,
  TAILADB_EM_X86_64 = 62,
  TAILADB_EM_AARCH64 = 183,
  TAILADB_ET_EXEC = 2,
  TAILADB_ET_DYN = 3,
  TAILADB_SHT_STRTAB = 3,
  TAILADB_SHT_DYNAMIC = 6,
  TAILADB_SHT_DYNSYM = 11,
  TAILADB_DT_NULL = 0,
  TAILADB_DT_NEEDED = 1,
  TAILADB_STB_WEAK = 2,
};

// 対象はリトルエンディアンの ELF64 に限定する。非整列の入力も memcpy で読む。
struct tailadb_elf_header {
  uint8_t ident[16];
  uint16_t type, machine;
  uint32_t version;
  uint64_t entry, program_offset, section_offset;
  uint32_t flags;
  uint16_t header_size, program_size, program_count, section_size, section_count, names_index;
};

struct tailadb_elf_section {
  uint32_t name, type;
  uint64_t flags, address, offset, size;
  uint32_t link, info;
  uint64_t alignment, entry_size;
};

struct tailadb_elf_symbol {
  uint32_t name;
  uint8_t info, other;
  uint16_t section_index;
  uint64_t value, size;
};

struct tailadb_elf_dynamic {
  int64_t tag;
  uint64_t value;
};

_Static_assert(sizeof(struct tailadb_elf_header) == 64, "ELF64 Ehdr");
_Static_assert(sizeof(struct tailadb_elf_section) == 64, "ELF64 Shdr");
_Static_assert(sizeof(struct tailadb_elf_symbol) == 24, "ELF64 Sym");
_Static_assert(sizeof(struct tailadb_elf_dynamic) == 16, "ELF64 Dyn");

struct tailadb_elf_table {
  const uint8_t *entries;
  size_t count;
  const char *strings;
  size_t string_size;
};

struct tailadb_elf_image {
  struct tailadb_elf_table symbols, dynamic;
};

static inline bool tailadb_elf_range(size_t size, uint64_t offset, uint64_t length) {
  return offset <= size && length <= size - offset;
}

static inline bool tailadb_elf_parse(const uint8_t *data, size_t size, uint16_t machine,
                                     bool daemon, struct tailadb_elf_image *image) {
  struct tailadb_elf_header header;
  const uint16_t endian = 1;
  if (!data || size < sizeof(header) || *(const unsigned char *)&endian != 1)
    return false;
  memcpy(&header, data, sizeof(header));
  if (memcmp(header.ident, "\177ELF\002\001\001", 7) || header.version != 1 ||
      header.header_size != sizeof(header) || header.machine != machine ||
      (machine != TAILADB_EM_AARCH64 && machine != TAILADB_EM_X86_64) ||
      (header.type != TAILADB_ET_DYN && !(daemon && header.type == TAILADB_ET_EXEC)) ||
      header.section_size != sizeof(struct tailadb_elf_section) || !header.section_count ||
      header.section_count > TAILADB_ELF_MAX_SECTIONS || header.section_offset < sizeof(header) ||
      !tailadb_elf_range(size, header.section_offset,
                         (uint64_t)header.section_count * header.section_size))
    return false;

  *image = (struct tailadb_elf_image){0};
  const uint8_t *sections = data + header.section_offset;
  for (size_t i = 0; i < header.section_count; i++) {
    struct tailadb_elf_section section, strings;
    memcpy(&section, sections + i * sizeof(section), sizeof(section));
    if (section.type != TAILADB_SHT_DYNSYM && section.type != TAILADB_SHT_DYNAMIC)
      continue;

    bool symbols = section.type == TAILADB_SHT_DYNSYM;
    struct tailadb_elf_table *table = symbols ? &image->symbols : &image->dynamic;
    size_t width = symbols ? sizeof(struct tailadb_elf_symbol) : sizeof(struct tailadb_elf_dynamic);
    size_t limit = symbols ? TAILADB_ELF_MAX_SYMBOLS : TAILADB_ELF_MAX_DYNAMIC;
    // 複数の候補がある場合、一部だけを監査して通さない。
    if (table->entries || section.entry_size != width || !section.size || section.size % width ||
        section.size / width > limit || !tailadb_elf_range(size, section.offset, section.size) ||
        section.link >= header.section_count)
      return false;

    memcpy(&strings, sections + section.link * sizeof(strings), sizeof(strings));
    if (strings.type != TAILADB_SHT_STRTAB || !strings.size ||
        !tailadb_elf_range(size, strings.offset, strings.size))
      return false;
    table->entries = data + section.offset;
    table->count = section.size / width;
    table->strings = (const char *)(data + strings.offset);
    table->string_size = strings.size;
    // 末尾の NUL を必須にすると、範囲内の全参照が必ず表内で終端する。
    if (table->strings[0] || table->strings[table->string_size - 1])
      return false;
  }
  return image->symbols.entries != NULL;
}

static inline enum tailadb_elf_audit_status
tailadb_elf_needed(const struct tailadb_elf_table *table) {
  bool auth = false, libc = false;
  if (!table->entries)
    return TAILADB_ELF_AUDIT_MISSING_NEEDED;
  for (size_t i = 0; i < table->count; i++) {
    struct tailadb_elf_dynamic entry;
    memcpy(&entry, table->entries + i * sizeof(entry), sizeof(entry));
    if (entry.tag == TAILADB_DT_NULL)
      return auth && libc ? TAILADB_ELF_AUDIT_OK : TAILADB_ELF_AUDIT_MISSING_NEEDED;
    if (entry.tag != TAILADB_DT_NEEDED)
      continue;
    if (entry.value >= table->string_size)
      return TAILADB_ELF_AUDIT_INVALID_ELF;
    const char *name = table->strings + entry.value;
    auth |= !strcmp(name, "libadbd_auth.so");
    libc |= !strcmp(name, "libc.so");
  }
  return TAILADB_ELF_AUDIT_INVALID_ELF;
}

static inline bool tailadb_elf_symbol_matches(const char *name, const char *expected) {
  size_t length = strlen(expected);
  return !strncmp(name, expected, length) && (!name[length] || name[length] == '@');
}

static inline enum tailadb_elf_audit_status
tailadb_elf_auth_symbols(const struct tailadb_elf_table *table, bool daemon, bool *defines_message,
                         bool *has_max_version) {
  // policy.c が介入する関数。先頭の 6 個は全て必須。
  static const char *const interposed[] = {
      "adbd_auth_new",
      "adbd_auth_run",
      "adbd_auth_get_public_keys",
      "adbd_auth_notify_auth",
      "adbd_auth_notify_disconnect",
      "adbd_auth_prompt_user",
      "adbd_auth_delete",
      "adbd_auth_prompt_user_with_id",
      "adbd_auth_tls_device_connected",
      "adbd_auth_tls_device_disconnected",
      "adbd_auth_get_max_version",
      "adbd_auth_supports_feature",
      "adbd_auth_send_tls_server_port",
      "adbd_auth_register_service",
      "adbd_auth_unregister_service",
  };

  enum { symbol_count = sizeof(interposed) / sizeof(interposed[0]), required_count = 6 };

  _Static_assert(symbol_count <= 32, "認証関数のビット集合が不足しています");
  const uint32_t required = (UINT32_C(1) << required_count) - 1;
  uint32_t found = 0;
  for (size_t i = 0; i < table->count; i++) {
    struct tailadb_elf_symbol symbol;
    memcpy(&symbol, table->entries + i * sizeof(symbol), sizeof(symbol));
    if (symbol.name >= table->string_size)
      return TAILADB_ELF_AUDIT_INVALID_ELF;
    const char *name = table->strings + symbol.name;
    if (strncmp(name, "adbd_auth_", sizeof("adbd_auth_") - 1))
      continue;
    if (!daemon) {
      if (symbol.section_index && tailadb_elf_symbol_matches(name, "adbd_auth_send_message"))
        *defines_message = true;
      continue;
    }
    if (symbol.section_index)
      continue;
    if (tailadb_elf_symbol_matches(name, "adbd_auth_send_message")) {
      if ((symbol.info >> 4) != TAILADB_STB_WEAK || *defines_message)
        return TAILADB_ELF_AUDIT_UNSAFE_WEAK_SYMBOL;
      continue;
    }
    size_t index = 0;
    while (index < symbol_count && !tailadb_elf_symbol_matches(name, interposed[index]))
      index++;
    if (index == symbol_count)
      return TAILADB_ELF_AUDIT_UNKNOWN_AUTH_SYMBOL;
    found |= UINT32_C(1) << index;
    if (tailadb_elf_symbol_matches(name, "adbd_auth_get_max_version"))
      *has_max_version = true;
  }
  if (daemon && (found & required) != required)
    return TAILADB_ELF_AUDIT_MISSING_AUTH_SYMBOL;
  return TAILADB_ELF_AUDIT_OK;
}

static inline enum tailadb_elf_audit_status
tailadb_elf_audit_buffers(const uint8_t *adbd_buf, size_t adbd_size, const uint8_t *auth_buf,
                          size_t auth_size, uint16_t expected_machine, int sdk,
                          struct tailadb_elf_audit_result *out) {
  if (out)
    out->policy_abi = NULL;
  if (sdk != 36 && sdk != 37)
    return TAILADB_ELF_AUDIT_UNSUPPORTED_SDK;
  struct tailadb_elf_image adbd, auth;
  if (!out || adbd_size > TAILADB_ELF_ADBD_LIMIT || auth_size > TAILADB_ELF_AUTH_LIMIT ||
      !tailadb_elf_parse(adbd_buf, adbd_size, expected_machine, true, &adbd) ||
      !tailadb_elf_parse(auth_buf, auth_size, expected_machine, false, &auth))
    return TAILADB_ELF_AUDIT_INVALID_ELF;

  enum tailadb_elf_audit_status status = tailadb_elf_needed(&adbd.dynamic);
  if (status != TAILADB_ELF_AUDIT_OK)
    return status;
  // weak 参照の解決先がないことを判定するため、ライブラリを先に調べる。
  bool defines_message = false, has_max_version = false;
  status = tailadb_elf_auth_symbols(&auth.symbols, false, &defines_message, &has_max_version);
  if (status != TAILADB_ELF_AUDIT_OK)
    return status;
  status = tailadb_elf_auth_symbols(&adbd.symbols, true, &defines_message, &has_max_version);
  if (status == TAILADB_ELF_AUDIT_OK)
    out->policy_abi = sdk == 37 && has_max_version ? "android17" : "android16";
  return status;
}

static inline uint8_t *tailadb_elf_read(const char *path, size_t limit, size_t *size) {
  if (!path)
    return NULL;
  int fd = open(path, O_RDONLY | O_CLOEXEC | O_NOFOLLOW | O_NONBLOCK);
  if (fd < 0)
    return NULL;
  struct stat st;
  uint8_t *data = NULL;
  if (!fstat(fd, &st) && S_ISREG(st.st_mode) && st.st_size > 0 && (uint64_t)st.st_size <= limit) {
    *size = (size_t)st.st_size;
    data = malloc(*size);
    for (size_t done = 0; data && done < *size;) {
      ssize_t got = read(fd, data + done, *size - done);
      if (got < 0 && errno == EINTR)
        continue;
      if (got <= 0) {
        free(data);
        data = NULL;
        break;
      }
      done += (size_t)got;
    }
  }
  close(fd);
  return data;
}

static inline enum tailadb_elf_audit_status
tailadb_elf_audit_files(const char *adbd_path, const char *auth_path, uint16_t expected_machine,
                        int sdk, struct tailadb_elf_audit_result *out) {
  if (out)
    out->policy_abi = NULL;
  if (sdk != 36 && sdk != 37)
    return TAILADB_ELF_AUDIT_UNSUPPORTED_SDK;
  size_t adbd_size = 0, auth_size = 0;
  uint8_t *adbd = tailadb_elf_read(adbd_path, TAILADB_ELF_ADBD_LIMIT, &adbd_size);
  if (!adbd)
    return TAILADB_ELF_AUDIT_READ_FAILED;
  uint8_t *auth = tailadb_elf_read(auth_path, TAILADB_ELF_AUTH_LIMIT, &auth_size);
  enum tailadb_elf_audit_status status = TAILADB_ELF_AUDIT_READ_FAILED;
  if (auth)
    status =
        tailadb_elf_audit_buffers(adbd, adbd_size, auth, auth_size, expected_machine, sdk, out);
  free(auth);
  free(adbd);
  return status;
}

#endif
