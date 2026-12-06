The distro process checker scans process roots, working directories, open files and mappings without sending signals. It is built as a static ARM64 executable.

Build from the project root:

```sh
aarch64-linux-gnu-gcc -O2 -static -Wall -Wextra -Werror native/distro-probe.c -o app/src/main/assets/distro-probe
aarch64-linux-gnu-strip app/src/main/assets/distro-probe
```

The APK includes the existing LIBC-LICENSE.txt for its statically linked libc. Runtime cleanup checks are in /root/pp1.helper/reports/test-distro-cleanup-fixture.py in the local build workspace and use only owned temporary files and mounts.
