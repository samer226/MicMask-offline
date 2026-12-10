# MicMask module third-party notices

| Component | Purpose | License |
| --- | --- | --- |
| [GlassMic](https://github.com/lm060719/glassmic-module) (c33b2d2) | Structural reference and partly adapted code for in-process audio supply: Zygisk loader structure, AudioRecord / AAudio / OpenSL recording hooks, per-stream readers and resampling (`native/backend.cpp`, `native/opensl.cpp`, `native/reader.h`, `native/loader.cpp`) | GPL-3.0 (`glassmic-GPL-3.0.txt`) |
| [ShadowHook](https://github.com/bytedance/android-inline-hook) v2.0.1 | inline hook (statically linked into `libmicmask_zyg.so`; `libshadowhook_nothing.so`) | MIT (`shadowhook-MIT.txt`) |
| [zygisk-module-sample](https://github.com/topjohnwu/zygisk-module-sample) `zygisk.hpp` (7bb941ac) | Zygisk API header | ISC (`zygisk-ISC.txt`) |

MicMask itself is GPL-3.0-or-later; the source is at https://github.com/Taocrypt/MicMask (the module's native source is in the `native/` directory of the zip; dependencies are downloaded by `native/prepare_deps.py` with sha256 pinned in `deps.lock.json`).
