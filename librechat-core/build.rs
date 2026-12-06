fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android") {
        // Defer C++ runtime resolution to clang++ so 26/ dynamic libc.so is never shadowed by parent static libc.a.
        println!("cargo:rustc-link-arg=-Wl,-Bstatic");
        println!("cargo:rustc-link-arg=-lc++_static");
        println!("cargo:rustc-link-arg=-lc++abi");
        println!("cargo:rustc-link-arg=-Wl,-Bdynamic");
    }
}
