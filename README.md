# 0xVanity

Terminal-style EVM vanity address generator for Android.

## Availability
- Android

## Download APK
[Click here to download](https://drive.google.com/file/d/1C6EFmmjrgrfRj_XMC4BkrDVAGml9nliR/view?usp=drive_link)

## PC Setup (Windows)
1. Download Visual Studio Installer (Community).
2. Select the **Desktop development with C++** workload.
3. In the workload details, keep only:
   - MSVC Build Tools for x64/x86
   - Windows SDK (10 or 11)
   - C++ CMake tools for Windows

## PC Usage
Open Command Prompt and run:
```bash
cd rust-vanity
.\target\release\rust-vanity.exe --suffix 00000000 --threads 16 --batch 5000
```

Replace `--threads 16` with your own thread count.  
To find your thread count, open **Task Manager** → **Performance** → check **Logical processors**.  
If it shows 10, use `--threads 10`.
Close unnecessary tasks to maximize speed.  
The example suffix above is `00000000`.
