// SPDX-License-Identifier: MIT
#define _GNU_SOURCE
#include "../native/elf_audit.h"
#include <assert.h>
#include <stddef.h>
#include <stdio.h>

enum { STRINGS = 1, SYMBOLS = 2, DYNAMIC = 3 };
enum { BIND_GLOBAL = 1, BIND_WEAK = 2 };

struct fixture {
  struct tailadb_elf_header header;
  struct tailadb_elf_section sections[4];
  struct tailadb_elf_symbol symbols[24];
  struct tailadb_elf_dynamic dynamic[3];
  // 実行ファイルの下限を満たし、末尾の文字列が欠けるケースも検査する。
  uint8_t padding[TAILADB_ADBD_MIN_BYTES];
  char strings[1024];
};

static uint32_t add_string(struct fixture *elf, const char *name) {
  size_t offset = elf->sections[STRINGS].size;
  size_t length = strlen(name) + 1;
  assert(offset + length <= sizeof(elf->strings));
  memcpy(elf->strings + offset, name, length);
  elf->sections[STRINGS].size += length;
  return (uint32_t)offset;
}

static void add_symbol(struct fixture *elf, const char *name, unsigned binding, bool defined) {
  size_t index = elf->sections[SYMBOLS].size / sizeof(elf->symbols[0]);
  assert(index < sizeof(elf->symbols) / sizeof(elf->symbols[0]));
  elf->symbols[index] = (struct tailadb_elf_symbol){
      .name = add_string(elf, name),
      .info = (uint8_t)((binding << 4) | 2),
      .section_index = defined ? 1 : 0,
  };
  elf->sections[SYMBOLS].size += sizeof(elf->symbols[0]);
}

static struct fixture make_elf(bool daemon, bool mainline) {
  struct fixture elf = {
      .header = {.ident = {0x7f, 'E', 'L', 'F', 2, 1, 1},
                 .type = 3,
                 .machine = 183,
                 .version = 1,
                 .header_size = 64,
                 .section_offset = offsetof(struct fixture, sections),
                 .section_count = daemon ? 4 : 3,
                 .section_size = 64},
      .sections =
          {
              [STRINGS] = {.type = 3, .offset = offsetof(struct fixture, strings), .size = 1},
              [SYMBOLS] = {.type = 11,
                           .offset = offsetof(struct fixture, symbols),
                           .link = STRINGS,
                           .entry_size = 24,
                           .size = 24},
              [DYNAMIC] = {.type = 6,
                           .offset = offsetof(struct fixture, dynamic),
                           .link = STRINGS,
                           .entry_size = 16,
                           .size = 48},
          },
  };
  if (!daemon) {
    add_symbol(&elf, "adbd_auth_new", BIND_GLOBAL, true);
    return elf;
  }
  elf.dynamic[0] = (struct tailadb_elf_dynamic){1, add_string(&elf, "libadbd_auth.so")};
  elf.dynamic[1] = (struct tailadb_elf_dynamic){1, add_string(&elf, "libc.so")};
  const char *imports[] = {
      "adbd_auth_new",
      "adbd_auth_run",
      "adbd_auth_get_public_keys",
      "adbd_auth_notify_auth",
      "adbd_auth_notify_disconnect",
      "adbd_auth_prompt_user",
      "adbd_auth_prompt_user_with_id",
      "adbd_auth_tls_device_connected",
      "adbd_auth_tls_device_disconnected",
  };
  for (size_t i = 0; i < sizeof(imports) / sizeof(imports[0]); i++)
    add_symbol(&elf, imports[i], BIND_GLOBAL, false);
  if (mainline) {
    add_symbol(&elf, "adbd_auth_register_service", BIND_GLOBAL, false);
    add_symbol(&elf, "adbd_auth_send_tls_server_port", BIND_GLOBAL, false);
    add_symbol(&elf, "adbd_auth_unregister_service", BIND_GLOBAL, false);
    add_symbol(&elf, "adbd_auth_get_max_version", BIND_GLOBAL, false);
  }
  return elf;
}

static size_t elf_size(const struct fixture *elf) {
  return offsetof(struct fixture, strings) + elf->sections[STRINGS].size;
}

static void expect(const struct fixture *adbd, const struct fixture *auth, int sdk,
                   enum tailadb_elf_audit_status expected, const char *abi) {
  struct tailadb_elf_audit_result result = {.policy_abi = "stale"};
  assert(tailadb_elf_audit_buffers((const uint8_t *)adbd, elf_size(adbd), (const uint8_t *)auth,
                                   elf_size(auth), 183, sdk, &result) == expected);
  if (abi)
    assert(result.policy_abi && !strcmp(result.policy_abi, abi));
  else
    assert(!result.policy_abi);
}

static void test_sdk_and_abi(void) {
  struct fixture adbd = make_elf(true, true), auth = make_elf(false, false);
  struct fixture legacy = make_elf(true, false);
  legacy.header.type = 2;
  expect(&adbd, &auth, 29, TAILADB_ELF_AUDIT_UNSUPPORTED_SDK, NULL);
  for (int sdk = 30; sdk <= 39; sdk++) {
    expect(&legacy, &auth, sdk, TAILADB_ELF_AUDIT_OK, "android16");
    expect(&adbd, &auth, sdk, TAILADB_ELF_AUDIT_OK, "android17");
  }

  // ライブラリのエクスポートだけでは ABI を切り替えない。
  add_symbol(&auth, "adbd_auth_get_max_version@@LIBADBD_AUTH", BIND_GLOBAL, true);
  add_symbol(&legacy, "adbd_auth_delete", BIND_GLOBAL, false);
  add_symbol(&legacy, "adbd_auth_supports_feature", BIND_GLOBAL, false);
  add_symbol(&legacy, "adbd_auth_send_message@LIBADBD_AUTH", BIND_WEAK, false);
  expect(&legacy, &auth, 38, TAILADB_ELF_AUDIT_OK, "android16");
  add_symbol(&legacy, "adbd_auth_get_max_version@LIBADBD_AUTH", BIND_GLOBAL, false);
  add_symbol(&legacy, "other_function", BIND_GLOBAL, false);
  expect(&legacy, &auth, 30, TAILADB_ELF_AUDIT_OK, "android17");
}

static void test_message_and_unknown_imports(void) {
  const unsigned bindings[] = {BIND_GLOBAL, BIND_WEAK};
  for (size_t i = 0; i < sizeof(bindings) / sizeof(bindings[0]); i++) {
    struct fixture adbd = make_elf(true, true), auth = make_elf(false, false);
    add_symbol(&adbd, "adbd_auth_send_message", bindings[i], false);
    expect(&adbd, &auth, 36, TAILADB_ELF_AUDIT_OK, "android17");
    add_symbol(&auth, "adbd_auth_send_message@@LIBADBD_AUTH", BIND_GLOBAL, true);
    expect(&adbd, &auth, 37, TAILADB_ELF_AUDIT_OK, "android17");
    expect(&adbd, &auth, 38, TAILADB_ELF_AUDIT_OK, "android17");

    struct fixture unknown = adbd;
    add_symbol(&unknown, "adbd_auth_v99_secret", bindings[i], false);
    expect(&unknown, &auth, 39, TAILADB_ELF_AUDIT_UNKNOWN_AUTH_SYMBOL, NULL);
    unknown = adbd;
    add_symbol(&unknown, "adbd_auth_new_extra@LIBADBD_AUTH", bindings[i], false);
    expect(&unknown, &auth, 37, TAILADB_ELF_AUDIT_UNKNOWN_AUTH_SYMBOL, NULL);
  }
}

static void test_required_symbols_and_libraries(void) {
  struct fixture adbd = make_elf(true, true), auth = make_elf(false, false);
  struct fixture altered;
  for (int i = 1; i <= 6; i++) {
    altered = adbd;
    altered.symbols[i].section_index = 1;
    expect(&altered, &auth, 37, TAILADB_ELF_AUDIT_MISSING_AUTH_SYMBOL, NULL);
  }
  for (int i = 0; i < 2; i++) {
    altered = adbd;
    altered.dynamic[i].tag = 14;
    expect(&altered, &auth, 37, TAILADB_ELF_AUDIT_MISSING_NEEDED, NULL);
  }
  altered = adbd;
  altered.header.section_count = 3;
  expect(&altered, &auth, 37, TAILADB_ELF_AUDIT_MISSING_NEEDED, NULL);
}

static void test_bounds(void) {
  struct fixture adbd = make_elf(true, true), auth = make_elf(false, false);
  struct tailadb_elf_audit_result result;
  const uint8_t *a = (const uint8_t *)&adbd, *b = (const uint8_t *)&auth;
  size_t n = elf_size(&adbd), m = elf_size(&auth);
  for (size_t i = 0; i < n; i++)
    assert(tailadb_elf_audit_buffers(a, i, b, m, 183, 37, &result) ==
           TAILADB_ELF_AUDIT_INVALID_ELF);
  for (size_t i = 0; i < m; i++)
    assert(tailadb_elf_audit_buffers(a, n, b, i, 183, 37, &result) ==
           TAILADB_ELF_AUDIT_INVALID_ELF);
  assert(tailadb_elf_audit_buffers(a, n, b, m, 62, 37, &result) == TAILADB_ELF_AUDIT_INVALID_ELF);
  assert(tailadb_elf_audit_buffers(NULL, n, b, m, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_INVALID_ELF);
  assert(tailadb_elf_audit_buffers(a, SIZE_MAX, b, m, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_INVALID_ELF);
  assert(tailadb_elf_audit_buffers(a, n, b, SIZE_MAX, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_INVALID_ELF);

  uint8_t unaligned[sizeof(adbd) + 1];
  memcpy(unaligned + 1, a, n);
  assert(tailadb_elf_audit_buffers(unaligned + 1, n, b, m, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_OK);

  // 各破損を独立に注入し、別のエラーが先に検出されないようにする。
#define REJECT(field, value)                                                                       \
  do {                                                                                             \
    struct fixture broken = adbd;                                                                  \
    broken.field = (value);                                                                        \
    expect(&broken, &auth, 37, TAILADB_ELF_AUDIT_INVALID_ELF, NULL);                               \
  } while (0)
  REJECT(header.ident[0], 0);
  REJECT(header.ident[4], 1);
  REJECT(header.ident[5], 2);
  REJECT(header.type, 1);
  REJECT(header.section_count, 4097);
  REJECT(header.section_size, 63);
  REJECT(header.section_offset, UINT64_MAX - 32);
  REJECT(sections[STRINGS].offset, UINT64_MAX);
  REJECT(sections[STRINGS].type, 1);
  REJECT(sections[SYMBOLS].offset, UINT64_MAX - 1);
  REJECT(sections[SYMBOLS].size, 262145 * 24);
  REJECT(sections[SYMBOLS].entry_size, 0);
  REJECT(sections[SYMBOLS].link, UINT32_MAX);
  REJECT(sections[DYNAMIC].offset, UINT64_MAX);
  REJECT(sections[DYNAMIC].link, SYMBOLS);
  REJECT(sections[DYNAMIC].size, 47);
  REJECT(sections[DYNAMIC].entry_size, 1);
  REJECT(sections[0], adbd.sections[SYMBOLS]);
  REJECT(sections[0], adbd.sections[DYNAMIC]);
  REJECT(dynamic[0].value, UINT64_MAX);
  REJECT(dynamic[2].tag, 1);
  REJECT(symbols[1].name, UINT32_MAX);
  REJECT(strings[adbd.sections[STRINGS].size - 1], 'x');
#undef REJECT

  struct fixture broken_auth = auth;
  broken_auth.symbols[1].name = UINT32_MAX;
  expect(&adbd, &broken_auth, 37, TAILADB_ELF_AUDIT_INVALID_ELF, NULL);
  broken_auth = auth;
  broken_auth.strings[broken_auth.sections[STRINGS].size - 1] = 'x';
  expect(&adbd, &broken_auth, 37, TAILADB_ELF_AUDIT_INVALID_ELF, NULL);
  auth.header.type = 2;
  expect(&adbd, &auth, 37, TAILADB_ELF_AUDIT_INVALID_ELF, NULL);
  auth.header.type = 3;
  auth.header.machine = 62;
  expect(&adbd, &auth, 37, TAILADB_ELF_AUDIT_INVALID_ELF, NULL);
  adbd.header.machine = 62;
  assert(tailadb_elf_audit_buffers(a, n, b, m, 62, 37, &result) == TAILADB_ELF_AUDIT_OK);
  auth.header.section_count = 2;
  assert(tailadb_elf_audit_buffers(a, n, b, m, 62, 37, &result) == TAILADB_ELF_AUDIT_INVALID_ELF);
}

static void test_files(void) {
  char folder[] = "/tmp/tailadb-elf-XXXXXX";
  assert(mkdtemp(folder));
  char daemon[128], library[128], link[128];
  snprintf(daemon, sizeof(daemon), "%s/adbd", folder);
  snprintf(library, sizeof(library), "%s/auth", folder);
  snprintf(link, sizeof(link), "%s/link", folder);
  struct fixture adbd = make_elf(true, true), auth = make_elf(false, false);
  int a = open(daemon, O_CREAT | O_EXCL | O_WRONLY, 0600);
  int b = open(library, O_CREAT | O_EXCL | O_WRONLY, 0600);
  assert(a >= 0 && b >= 0);
  assert(write(a, &adbd, elf_size(&adbd)) == (ssize_t)elf_size(&adbd));
  assert(write(b, &auth, elf_size(&auth)) == (ssize_t)elf_size(&auth));
  struct tailadb_elf_audit_result result;
  assert(tailadb_elf_audit_files(daemon, library, 183, 30, &result) == TAILADB_ELF_AUDIT_OK);
  assert(!strcmp(result.policy_abi, "android17"));
  assert(tailadb_elf_audit_files(daemon, library, 183, 37, &result) == TAILADB_ELF_AUDIT_OK);
  assert(!strcmp(result.policy_abi, "android17"));
  assert(tailadb_elf_audit_files(daemon, library, 183, 38, &result) == TAILADB_ELF_AUDIT_OK);
  assert(!strcmp(result.policy_abi, "android17"));
  assert(!symlink(daemon, link));
  assert(tailadb_elf_audit_files(link, library, 183, 37, &result) == TAILADB_ELF_AUDIT_READ_FAILED);
  assert(!result.policy_abi);
  assert(tailadb_elf_audit_files(daemon, folder, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_READ_FAILED);
  assert(tailadb_elf_audit_files(NULL, NULL, 183, 38, &result) == TAILADB_ELF_AUDIT_READ_FAILED);
  assert(tailadb_elf_audit_files(NULL, NULL, 183, 29, &result) ==
         TAILADB_ELF_AUDIT_UNSUPPORTED_SDK);
  assert(!ftruncate(b, 8 * 1024 * 1024 + 1));
  assert(tailadb_elf_audit_files(daemon, library, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_READ_FAILED);
  assert(!ftruncate(b, (off_t)elf_size(&auth)));
  assert(!ftruncate(a, TAILADB_ADBD_MAX_BYTES));
  assert(tailadb_elf_audit_files(daemon, library, 183, 37, &result) == TAILADB_ELF_AUDIT_OK);
  assert(!ftruncate(a, TAILADB_ADBD_MAX_BYTES + 1));
  assert(tailadb_elf_audit_files(daemon, library, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_READ_FAILED);
  assert(!ftruncate(a, TAILADB_ADBD_MIN_BYTES - 1));
  assert(tailadb_elf_audit_files(daemon, library, 183, 37, &result) ==
         TAILADB_ELF_AUDIT_READ_FAILED);
  assert(!close(a) && !close(b));
  assert(!unlink(link) && !unlink(daemon) && !unlink(library) && !rmdir(folder));
}

int main(void) {
  test_sdk_and_abi();
  test_message_and_unknown_imports();
  test_required_symbols_and_libraries();
  test_bounds();
  test_files();
  puts("ELF64 ABI audit: PASS");
  return 0;
}
