# Third-party notices

Doon is distributed under the GNU General Public License, version 2 (see
[LICENSE](LICENSE)). It builds on the work listed here.

## DOOM engine: PureDOOM

`app/src/main/cpp/PureDOOM.h` is [PureDOOM](https://github.com/Daivuk/PureDOOM)
by David St-Louis, a single-header port of the DOOM source code.

- Copyright (C) 1993-1996 id Software, Inc.
- Copyright (C) David St-Louis and the PureDOOM contributors.
- The DOOM source code was released by id Software under the GNU General
  Public License, version 2 (https://github.com/id-Software/DOOM). PureDOOM is
  published under the same licence.

The file is an unmodified upstream revision. The Android glue around it (`doom_jni.c` and the
Kotlin sources) is Copyright (C) 2026 John Knipper and is released under the
GNU General Public License, version 2 or (at your option) any later version.
Combined with the engine, the app as a whole is distributed under version 2.

## Game data: Freedoom

The released APK contains `freedoom1.wad` from
[Freedoom](https://freedoom.github.io/) (Phase 1), unmodified. The WAD is not
stored in this repository. Its licence:

```
Copyright © 2001-2024
Contributors to the Freedoom project.  All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are
met:

  * Redistributions of source code must retain the above copyright
    notice, this list of conditions and the following disclaimer.
  * Redistributions in binary form must reproduce the above copyright
    notice, this list of conditions and the following disclaimer in the
    documentation and/or other materials provided with the distribution.
  * Neither the name of the Freedoom project nor the names of its
    contributors may be used to endorse or promote products derived from
    this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS
IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A
PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER
OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

For a list of contributors to the Freedoom project, see the file
CREDITS.
```

## Nothing Glyph Matrix SDK

The app talks to the LED matrix through `glyph-matrix-sdk-2.0.aar` from the
[GlyphMatrix Developer Kit](https://github.com/Nothing-Developer-Programme/GlyphMatrix-Developer-Kit),
Copyright Nothing Technology Limited. The SDK is proprietary, is covered by
Nothing's own Glyph SDK licence agreement and is not part of this repository.
To build from source, download it from Nothing and accept their terms.

## Trademarks

DOOM is a registered trademark of id Software LLC. Nothing, Phone (3),
Phone (4a) Pro and Glyph are trademarks of Nothing Technology Limited. Doon is
a hobby project. It is not affiliated with, sponsored by or endorsed by
id Software, ZeniMax, Bethesda, Microsoft or Nothing.
