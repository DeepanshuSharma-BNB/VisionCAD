# VisionCAD

An Android project for scanning static objects from a Ray-Ban Meta camera stream or ordered photographs. The phone handles capture, matching, relative depth and export. The source and synthetic test scenes are public. Keep personal scans and release keys outside Git.

## Dependencies

Run `bash tools/model.sh` before the Android build. It checks the SHA-256 of the pinned, unmodified [LiteRT Community conversion](https://huggingface.co/litert-community/MiDaS-small) of [MiDaS Small](https://github.com/isl-org/MiDaS). The model provides relative inverse depth. See the [MIT license](app/src/main/assets/MIDAS-LICENSE.txt) and Ranftl et al., *Towards Robust Monocular Depth Estimation*.
