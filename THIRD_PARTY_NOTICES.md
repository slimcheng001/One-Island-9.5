# Third-party notices

## Mohnish Island

One Island 9.5's transient self-drawn island adapts gesture and motion concepts from
**Mohnish Island** (MIT License), https://github.com/mohnish-ydv/mohnish-island.
Reference commit: `c5251b71ed729d84975607bcbbb9736c682f2fa7` (2026-12-19).

Adapted concepts (reimplemented for this project's native Android views, not copied as a
whole):

- `Logic.kt` → `AnimTokens`: grow-in 300 ms, shrink-out 200 ms, content 200 ms, drag cap
  18 dp, expand/collapse timings and the compact-pill gesture reducer
  (`PillGestureReducer`: tap, rubber-band horizontal drag, 22% swipe threshold,
  next/previous swap, spring-back, tap-after-short-swipe).
- `OverlayController.kt`: grow from a 28 dp dot, expand spring
  (damping 0.88, stiffness 300), collapse spring (damping 0.92, stiffness 420),
  swipe-swap shrink → grow sequence, no idle pill after the last activity ends.

Mohnish Island is an independent project and does not endorse or sponsor One Island 9.5.
The adapted behavior is restyled for One UI 9.5 (black capsule, transient visibility,
only live activities).

```
MIT License

Copyright (c) 2026 Mohnish

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
