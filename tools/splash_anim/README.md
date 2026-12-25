# The start screen's drawing animation

`gen.py` makes `app/src/main/res/drawable/splash_anim.xml` (AnimatedVectorDrawable, start screen of Android 12+) from the shapes of `micmask-icon-rounded.svg`; its last frame looks like the icon. The timeline is in the section "Timeline" of gen.py (milliseconds, 1000 in all).

    pip install svgpathtools resvg-py pillow
    python3 tools/splash_anim/gen.py          # writes splash_anim.xml

Preview: `from gen import png; png(500).save('f.png')` draws the picture at 500 ms.
After changing the icon's shapes (SVG), change the path constants at the top of gen.py too, and export drawable-nodpi/splash_icon.png again (the still start icon of Android 11 and older, 1152x1152, the icon centred and 60 % wide).
