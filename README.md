# YoutubePreampBassline
MIT fork of Lorenzo Testa's YoutubePreamp (copyright 2019 Lorenzo Testa). Original LICENSE is preserved; TRIBU additions use LICENSE.TRIBU. Upstream: https://gitlab.com/kklorenzotesta/youtubepreamp

This is an honest source snapshot: the supplied local folder has no Git history. No upstream commit history has been invented. A history-preserving fork needs a verified upstream clone and a reviewed additions commit.
```powershell
node tools/test-dsp.js
# Compatible JDK and sbt required:
sbt chrome
```
In `chrome://extensions`, enable Developer mode, Load unpacked, choose `target/chrome`. See UPSTREAM-FORK.md for architecture and limitations. The existing external `chrome` build was not packaged because full source/build correspondence and bundled dependency licenses have not been verified. Rebuild before releasing an installable extension.


Original TRIBU code: MIT, Copyright (c) 2026 TribulationInc contributors. Other rights and notices remain with their owners.
