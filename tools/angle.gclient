# Muplar builds Metal only. Skip OpenCL's LLVM checkout and Dawn's dependencies.
solutions = [{
    "name": ".",
    "url": "https://chromium.googlesource.com/angle/angle.git",
    "managed": False,
    "custom_vars": {
        "checkout_angle_cl_deps": False,
        "checkout_angle_dawn_deps": False,
    },
}]
