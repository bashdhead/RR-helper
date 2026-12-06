package com.rr.helper;

/** Public image locations and immutable checksums; no pictures are bundled. */
final class WallpaperCatalog {
    static final String REVISION = "efeed646d00352a182fb3534708802af3f808f20";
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
        new Image("ubuntu-resolute.jpg", 223759L, "cea76737ed645975d95f2378c6e02557adc30ba78c813978277b0e8221a6aa88"),
        new Image("backbox.jpg", 207094L, "59017b5bb6df8bedf629b69477b996cff7c11ff705da2a87168553bba4089685"),
        new Image("centos.jpg", 270467L, "0e382498df01a275146e7b0f0a5fdbfcc4b7c1e80e6c06cabcea37e0598c24bf"),
        new Image("fedora.jpg", 210167L, "39f2f2ad204fda1e5a3db53c4412a60141da97af53d91e7ca96ed023d220415e"),
        new Image("parrot.jpg", 325433L, "a5b6f2f93cf75821f9359078dee584e3d0a0e62a7f58803e25bdc44a26537adc"),
        new Image("void.jpg", 187594L, "fed29b4bbddef8a0a9036dc7012d36a279aef446ba752c4323a7db52b22bf5b8"),
        new Image("opensuse.jpg", 222600L, "73b81b7c08b8e75673e6d57cdac280f9cc1769309f4ea0afb8ab158e63cef837"),
        new Image("postmarketos.jpg", 204778L, "147da044ca2e8df49cc39249790cfff6abfeb9d50324ff1cc720d9eba97ee9d4"),
        new Image("linux.jpg", 244366L, "fc1ebb0ed675aba61ef21cab9927145868625c6435bb9ec4ca0a7ad173540606")
    };
    static Image forDistro(String catalogId, String family) {
        String file;
        if ("ubuntu".equals(family)) {
            file="ubuntu-noble.jpg";
            for(String release:new String[]{"jammy","noble","questing","resolute"})
                if(("ubuntu-"+release).equals(catalogId))file=catalogId+".jpg";
        } else if ("kali".equals(family)) file="kali.jpg";
        else if ("alpine".equals(family)) file="alpine.jpg";
        else if ("debian".equals(family)) file="debian.jpg";
        else if ("opensuse".equals(family)||"opensuse-leap".equals(family)||"opensuse-tumbleweed".equals(family)) file="opensuse.jpg";
        else if ("postmarketos".equals(family)||"pmos".equals(family)||"nura".equals(family)) file="postmarketos.jpg";
        else if ("backbox".equals(family)||"centos".equals(family)||"fedora".equals(family)||"parrot".equals(family)||"void".equals(family)) file=family+".jpg";
        else file="linux.jpg";
        for(Image image:IMAGES)if(image.file.equals(file))return image;
        throw new IllegalArgumentException("No wallpaper is available for this distro.");
    }
    private WallpaperCatalog() {}
}
