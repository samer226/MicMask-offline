# pthkit: template pack for importing .pth on the phone

Generates app/src/main/assets/pthkit.zip (contains no model weights):

    python gen_all.py kit          # export fp32 / QDQ templates for 12 architectures from random weights, plus recipes (needs the RVC source and torch)
    python pack.py kit             # write the .plan text recipes and cal.bin (8 calibration feature segments, taken from calib.npz)
    cd kit && zip -9 ../pthkit.zip *.onnx *.plan cal.bin

The on-phone implementation is in core/.../PthImport.kt (.pth parsing, recipes, calibration, quantization, protobuf append-and-splice) and app/.../PthConvert.kt.
PC verification: `micmask.cli.PthTestKt <pth> <kit> <v2_40k_L35> <out.onnx>` in the `cli` module; phone_sim.py is a Python reference of the same algorithm.
