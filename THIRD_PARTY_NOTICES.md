# Third party notices

The published app contains the following work of others, besides what [NOTICE](NOTICE) describes.

| Component | Licence |
|---|---|
| [muse-gadget-sdk](https://github.com/facebookincubator/muse-gadget-sdk) (Kotlin port inherited from Muse_portal; the "Hey Muse" detector was removed) | Apache 2.0, Copyright (c) Meta Platforms, Inc. and affiliates |
| [Grok Gadgets protocol 0.1.0](https://github.com/adidshaft/grok-gadgets-gateway) (implemented, no code copied) | Apache 2.0 |
| [Vosk](https://github.com/alphacep/vosk-api) with [Kaldi](https://github.com/kaldi-asr/kaldi) and [OpenFst](https://www.openfst.org/) | Apache 2.0 |
| [Vosk French model](https://alphacephei.com/vosk/models) `vosk-model-small-fr-0.22` | Apache 2.0 |
| [Java Native Access](https://github.com/java-native-access/jna) | Apache 2.0 or LGPL 2.1, used here under Apache 2.0 |
| [OkHttp and Okio](https://square.github.io/okhttp/), Square | Apache 2.0 |
| [Kotlin standard library](https://kotlinlang.org/), JetBrains | Apache 2.0 |
| [Material Icons](https://fonts.google.com/icons), Google | Apache 2.0 |
| [Bouncy Castle](https://www.bouncycastle.org/) | Bouncy Castle licence, below |

The Apache License 2.0 is in [LICENSE](LICENSE). The "Hey Muse" model and the training-data credits that
were in `app/src/main/cpp/muse_wakeword/models/ATTRIBUTION.md` were removed with the native detector in
commit 2a00363. That file is not in this tree.

## Bouncy Castle licence

Copyright (c) 2000-2024 The Legion of the Bouncy Castle Inc. (https://www.bouncycastle.org)

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of
the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED
TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL
THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF
CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER
DEALINGS IN THE SOFTWARE.
