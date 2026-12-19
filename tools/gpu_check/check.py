"""Runs the app's GPU code (GpuPlan.kt) on this computer's graphics card and compares it with a plain implementation.
  GPU_CHECK=<folder> ./gradlew :app:testDebugUnitTest --tests '*GpuPlanTest'
  python check.py <folder>          needs numpy and moderngl, and a card with OpenGL 4.5
On laptops with two cards set SHIM_MCCOMPAT=0x800000001 to pick the NVIDIA one."""
import glob, json, os, sys, time
import numpy as np, moderngl
gl = moderngl.create_standalone_context(); print(gl.info['GL_RENDERER']); bad = 0
for d in sorted(glob.glob(os.path.join(sys.argv[1], '*/'))):
    p = json.load(open(os.path.join(d, 'plan.json'), encoding='utf-8')); rd = lambda n: open(os.path.join(d, n), 'rb').read()
    buf = [gl.buffer(reserve=max(16, s)) for s in p['sizes']]; buf[0].write(rd('0.bin')); buf[1].write(rd('1.bin'))
    for b in buf[2:]: b.write(np.full(b.size // 4, 1e3, 'f4').tobytes())   # leftovers of an earlier run must not matter
    w = [gl.buffer(rd(f'w{i}.bin')) for i in range(len(glob.glob(os.path.join(d, 'w*.bin'))))]; prog = {}; t = time.time()
    for s in p['passes']:
        c = prog.get(s['shader']) or prog.setdefault(s['shader'], gl.compute_shader(s['shader']))
        buf[s['read']].bind_to_storage_buffer(0); buf[s['write']].bind_to_storage_buffer(2)
        if s['weights'] >= 0: w[s['weights']].bind_to_storage_buffer(1)
        if s['add'] >= 0: buf[s['add']].bind_to_storage_buffer(3)
        if 'u' in c: c['u'].value = tuple(s['ints'])
        c.run(s['x'], s['y']); gl.memory_barrier()
    y = np.frombuffer(buf[7].read(), 'f4'); r = np.frombuffer(rd('ref.bin'), 'f4'); e = y[:len(r)] - r
    snr = 10 * np.log10(np.sum(r * r) / max(np.sum(e * e), 1e-30)); bad += not snr > 60
    print(f"{os.path.basename(d.rstrip('/' + os.sep))}: {len(p['passes'])} passes, {len(prog)} shaders, {1000 * (time.time() - t):.0f} ms with compiling, match {snr:.0f} dB, largest error {np.abs(e).max():.1e}")
sys.exit(1 if bad else 0)
