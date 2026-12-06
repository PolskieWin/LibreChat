fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android") {
        // oboe-sys omits C++ runtime linkage; resolve static C++ ABI at final cdylib link after object files.
        println!("cargo:rustc-link-arg=-Wl,-Bstatic");
        println!("cargo:rustc-link-arg=-lc++_static");
        println!("cargo:rustc-link-arg=-lc++abi");
        println!("cargo:rustc-link-arg=-Wl,-Bdynamic");
    }
}
