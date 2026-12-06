# TWRP for vayu with lix storage

Based on [WaLoVayu’s TWRP 3.7.1](https://github.com/WaLoVayu/POCOX3Pro-Common-Files/releases/tag/twrp). The only change is the Linux storage entry in `system/etc/twrp.flags`; the kernel and device trees are unchanged. The image was tested on the phone and lix storage worked.

[Download the recovery image and checksum](https://github.com/bashdhead/RR-helper/releases/tag/twrp-vayu-lix-3.7.1). RR Helper’s **Fetch TWRP** uses this image on vayu.

The ramdisk change is in [lix-storage.patch](lix-storage.patch). Original and patched image checksums are in [image.json](image.json).
