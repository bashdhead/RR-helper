# postmarketOS construction on a running Android phone

This implements userspace construction on Android for chroot and X11/VNC.
It does not run an unmodified desktop `pmbootstrap install` in a privileged
Android chroot. Booting the vayu mainline kernel remains a separate operation.

## Upstream code examined

- `https://wiki.nura.eco/wiki/Xiaomi_POCO_X3_Pro_(xiaomi-vayu)`.
- `https://github.com/hehcker/pmaports-vayu-overlay`: README, apply.sh,
  deviceinfo and STATUS.md. The deviceinfo requires 4096-byte image sectors,
  panel-specific DTBs, boot image generation and kernel flashing on updates.
- pmbootstrap `pmb/install/_install.py`: rootfs/package/provider construction,
  user setup, image construction and flashing output.
- pmbootstrap `pmb/chroot/mount.py`, `pmb/config/__init__.py`, and APK handling.
  Its ordinary bind mounts expose `/sys` and `/proc` to package scripts.
- pmaports postmarketos-base, device-xiaomi-vayu, postmarketos-mkinitfs and
  boot-deploy. Boot-deploy already has a chroot test; this port also withholds
  raw Android block devices and mount/flash capabilities from constructors.

## Android construction path

1. The existing resumable downloader checks the Alpine aarch64 bootstrap
   archive's SHA-256. This supplies APK and musl, not a pretend pmOS release.
2. The guarded installer extracts into an owned staging directory.
3. `distro-pmos-build.sh` verifies the native ARM64 constructor restrictions
   and provides the upstream APK public verification keys from `pmos-keys.tar`.
4. The constructor supplies an empty read-only sysfs, private minimal `/dev`
   and `/run`, and a read-only proc view with existing foreign root processes
   masked. It removes mount, reboot, module, ptrace, device-node creation and
   UID-impersonation capabilities. Seccomp also rejects those calls, signals
   to other processes and netlink sockets. This is a guard for trusted signed
   packages, not a general hostile-code container; this kernel lacks PID namespaces.
5. APK verifies signatures and installs `postmarketos-base`,
   `postmarketos-base-openrc` and `postmarketos-base-nofde` from upstream.
   The actual release package supplies `ID=nura` / `Nura edge`; os-release
   is never replaced with a fixture.
6. Setup configures Android internet groups and the normal prompt and launcher.
   Only a completed installation is published into the selected Linux filesystem.

The initial archive size excludes the subsequent signed package downloads.
Any isolation or APK transaction failure stops installation.

## Package and runtime compatibility

pmOS desktop planning, installation and VNC repair use the same package guard.
Routine terminal/X11 sessions see read-only sysfs and a masked `/dev/block`.
These mounts are private; Android device labels and mounts are not globally changed.

The newer musl/GLib combination requests file-existence flags unsupported by
some downstream kernels. A tiny musl-compatible DSO translates only `F_OK`
queries to the equivalent `newfstatat` operation, preserving symlink and
effective-ID semantics. Real read/write/execute permission checks still go
through libc. The DSO is loaded only inside pmOS, not Android or other distros.

Recent systemd-derived sysusers/tmpfiles helpers also report compatibility
warnings on this 4.14 kernel. The profile uses OpenRC and does not claim that
all native services, native boot, or Wayland desktops are validated.

## Existing images and partition rules

The filesystem probe reads the outer table and exact inner UUID/offset/length.
Physical partitions use a bounded device-mapper linear mapping because Android
SELinux can deny a loop worker access to a block partition. Regular image files
retain bounded loops. Mappings are removed after their final mount closes, and
fresh identity/range checks precede each mount.

The Installer method reuses mainline's sda-number/by-name selection and
protected-partition checks. It requires an inspectable Linux filesystem and
offers Keep for a detected distro. Formatting remains the separate typed-confirm
operation in Flasher. A package constructor is never given a block device.

The local cust test is explicitly authorized by this device's owner. A
root-owned mode-0600 marker binds permission to its exact device ID and size.
Cust remains protected by formatting policy; the marker permits only importing
an already-present inner filesystem. It is not a general cust-format exception.

On-phone test evidence and original backup metadata are retained in
`reports/pmos-android-port-20261206` and `reports/pmos-cust-20261206`.
