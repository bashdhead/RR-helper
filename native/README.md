The distro process checker scans process roots, working directories, open files and mappings without sending signals. It is built as a static ARM64 executable.

Build from the project root:

```sh
aarch64-linux-gnu-gcc -O2 -static -Wall -Wextra -Werror native/distro-probe.c -o app/src/main/assets/distro-probe
aarch64-linux-gnu-strip app/src/main/assets/distro-probe
```

The APK includes the existing LIBC-LICENSE.txt for its statically linked libc. Runtime cleanup checks are in /root/pp1.helper/reports/test-distro-cleanup-fixture.py in the local build workspace and use only owned temporary files and mounts.

The filesystem signature reader uses libblkid to identify filesystems and nested
GPT/MBR images, including pmbootstrap images with 4096-byte sectors. It opens the
input read-only and never mounts or modifies it.

```sh
aarch64-linux-gnu-gcc -O2 -static -Wall -Wextra -Werror native/filesystem-probe.c -lblkid -o app/src/main/assets/filesystem-probe
aarch64-linux-gnu-strip app/src/main/assets/filesystem-probe
```

Build dependency: `libblkid-dev`. Notices and LGPL terms are in
`app/src/main/assets/notices/`.

The same helper can map a verified inner filesystem range using an auto-clearing
loop device. `--image-mount DEVICE OFFSET LENGTH TARGET TYPE ro|rw` bounds the
mapping to that range; `--image-loop` and `--image-device` verify a loop's backing
inode/device and range before reuse. Android-side scripts enforce the protected
partition policy and match the UUID/range against a fresh partition-table probe.
Ordinary signature probing continues to open its input read-only.
