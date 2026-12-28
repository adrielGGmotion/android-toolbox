#!/usr/bin/env python3
"""Turns Material Symbols (rounded, filled, Apache 2.0) SVGs into vector drawables. Usage: icons.py <svg-400/rounded folder>
A name that ends in _line gets the outline instead: the navigation bar fills only the icon of the page you're on."""
import re,sys,os
src=sys.argv[1]; here=os.path.dirname(os.path.abspath(__file__)); out=here+'/../app/src/main/res/drawable'
for n in open(here+'/icons.txt').read().split():
    p=f'{src}/{n[:-5]}.svg' if n.endswith('_line') else f'{src}/{n}-fill.svg'
    if not os.path.exists(p): p=f'{src}/{n}.svg'
    if not os.path.exists(p): print('missing',n); continue
    d=re.search(r' d="([^"]+)"',open(p).read())[1]
    open(f'{out}/ic_{n}.xml','w').write(f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="960" android:viewportHeight="960"><group android:translateY="960"><path android:fillColor="#fff" android:pathData="{d}"/></group></vector>\n')
