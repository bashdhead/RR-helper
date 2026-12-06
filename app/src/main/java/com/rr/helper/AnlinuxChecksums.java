package com.rr.helper;

/** SHA-256 values of the ARM64 archives at the pinned AnLinux revision. */
final class AnlinuxChecksums {
    static String find(String id) {
        switch (id) {
            case "backbox": return "e04c10b28fe43761bba81f91f28f67f3f43cd5b706eeb104211bca23b9542639";
            case "centos-stream": return "daae7ca06a14e4dd7c12c6c1736670de56069683fe21156e1bb309ce14807a42";
            case "fedora": return "baade82fcea89be5986ee6e0dd3cd8ff04125bf7995c0e9fc3db5020fb0722fd";
            case "parrot": return "ae112980351cc828d1e1a187efaefef0888d96519ec71159fccf1a49d5a9176b";
            case "void": return "01a30f17ae06d4d5b322cd579ca971bc479e02cc284ec1e5a4255bea6bac3ce6";
            case "opensuse-leap": return "3652096eea5c43fd8a6cb0a0a8dd4f1076738f00793078541fadca71ad81e452";
            case "opensuse-tumbleweed": return "bdcb8522a9672cfa513081313b2788f8844340e800918d16a2154e4ed785a12a";
            default: throw new IllegalArgumentException("No verified ARM64 archive is available.");
        }
    }
    private AnlinuxChecksums() {}
}
