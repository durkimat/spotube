# How the voice download was made

From sherpa-onnx's `vits-piper-en_GB-vctk-medium` (full size): `model.onnx`, `tokens.txt`, `MODEL_CARD`, and of
`espeak-ng-data` only `phontab`, `phonindex`, `phondata`, `intonations`, `lang/gmw/en*` and `en_dict`.

`en_dict` was rebuilt so that "och" is said `0x` (as in "loch") and not "ock": add the line `och<tab>0x` to
`dictsource/en_list` of https://github.com/csukuangfj/espeak-ng and compile with `espeak_CompileDictionary`.

A new download needs a new name or release tag, and its checksum in `AndroidSpottyFlyVoiceDownload.kt`.
