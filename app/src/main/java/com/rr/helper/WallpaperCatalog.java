package com.rr.helper;

/** Public image locations and immutable checksums; no pictures are bundled. */
final class WallpaperCatalog {
    static final String REVISION = "40adc041f227062eddb6bf09297abd9107f07476";
    static final String BASE = "https://raw.githubusercontent.com/bashdhead/RR-helper/" + REVISION + "/wallpapers/";
    static final class Image {
        final String file, sha256;
        final long bytes;
        Image(String file, long bytes, String sha256) { this.file=file;this.bytes=bytes;this.sha256=sha256; }
        String url() { return BASE + file; }
    }
    static final Image[] IMAGES = {
        new Image("alpine.jpg", 175138L, "36096f528ef58e5561dfe10a4f187e86d953d637ebffbb1f8ba41e6dd20952fa"),
        new Image("debian.jpg", 116845L, "d427f608825de947ee0b566528cd6241632ff29f359175c6fc4d798228653ac6"),
        new Image("kali.jpg", 790287L, "edb96853b593762e036285f32e3fcabe2ecbeef9b06aea58d3726c66df9d22fd"),
        new Image("ubuntu-jammy.jpg", 225102L, "f8fa7b2ed286f15901646e831e4e56ac858c295dce8f5e9fedbf3e46e0209340"),
        new Image("ubuntu-noble.jpg", 139099L, "d4d9c12463f74344c598e747dff594fe4a45c4f3fa036d0cdfbf9c7848a127c9"),
        new Image("ubuntu-questing.jpg", 204467L, "c4b696ea520ac98bafeedbacbeef9f9ca18646b9b7c08eb59ac5757b328a5035"),
        new Image("ubuntu-resolute.jpg", 223759L, "cea76737ed645975d95f2378c6e02557adc30ba78c813978277b0e8221a6aa88")
    };
    static Image forDistro(String catalogId, String family) {
        String file;
        if ("ubuntu".equals(family)) {
            file="ubuntu-noble.jpg";
            for(String release:new String[]{"jammy","noble","questing","resolute"})
                if(("ubuntu-"+release).equals(catalogId))file=catalogId+".jpg";
        } else if ("kali".equals(family)) file="kali.jpg";
        else if ("alpine".equals(family)) file="alpine.jpg";
        else file="debian.jpg";
        for(Image image:IMAGES)if(image.file.equals(file))return image;
        throw new IllegalArgumentException("No wallpaper is available for this distro.");
    }
    private WallpaperCatalog() {}
}
