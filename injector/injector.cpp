#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#include <windows.h>
#include <bcrypt.h>
#include <tlhelp32.h>
#include <commdlg.h>
#include <psapi.h>
#include <string>
#include <vector>
#include <fstream>
#include <filesystem>
#include <cstring>

#pragma comment(lib, "bcrypt.lib")

namespace fs = std::filesystem;

#define IDR_LOADER_DLL 101
#define IDR_CLIENT_JAR 102

// ─── encrypted payload key ──────────────────────────────────────────────────
// The AES-256 key is stored XOR-obfuscated so it never appears as a contiguous
// byte string in the binary. build.ps1 encrypts both resources with the same
// key; this table is only the masked form.
static const unsigned char OBF_KEY[32] = {
    0xF9, 0x86, 0x08, 0xEF, 0xB5, 0xC6, 0x8C, 0x45,
    0xA3, 0x9B, 0xD5, 0x69, 0xDD, 0xEE, 0x88, 0x28,
    0xDE, 0x86, 0x8D, 0x23, 0xE3, 0xE0, 0x58, 0xC3,
    0xD3, 0xCB, 0xBB, 0xC0, 0xAD, 0xFE, 0xA0, 0x5E
};

static void DerivePayloadKey(unsigned char out[32]) {
    for (int i = 0; i < 32; ++i) {
        out[i] = (unsigned char)(OBF_KEY[i] ^ (unsigned char)(0x5A + i * 0x1D));
    }
}

// ─── colours ────────────────────────────────────────────────────────────────
static const COLORREF BG   = RGB(0x11, 0x11, 0x11);   // near-black
static const COLORREF FG   = RGB(0xFF, 0xFF, 0xFF);   // white logo / line
static const COLORREF FGST = RGB(0x88, 0x88, 0x88);   // grey status text

// ─── window geometry ────────────────────────────────────────────────────────
static const int WIN_W = 480;
static const int WIN_H = 300;

// ─── globals ────────────────────────────────────────────────────────────────
static HINSTANCE g_hInst   = nullptr;
static HWND      g_hWnd    = nullptr;
static HWND      g_hStatus = nullptr;      // STATIC label — status line only
static HBRUSH    g_hBgBrush = nullptr;

// Defined ahead.
static std::wstring GetExeDir();
static std::wstring FindJarFile();

// ─── resource helpers ───────────────────────────────────────────────────────
// Decrypts an embedded resource: [magic "EUC1"][16-byte IV][AES-256-CBC].
// Returns false on a malformed header or a padding/auth failure, so a corrupted
// or swapped resource can never be silently used.
static bool DecryptPayload(const unsigned char* in, size_t inLen,
        std::vector<unsigned char>& out) {
    if (!in || inLen < 4 + 16 + 16) return false;
    if (memcmp(in, "EUC1", 4) != 0) return false;

    unsigned char key[32];
    DerivePayloadKey(key);

    unsigned char iv[16];
    memcpy(iv, in + 4, sizeof(iv));
    const unsigned char* ct = in + 20;
    ULONG ctLen = static_cast<ULONG>(inLen - 20);

    BCRYPT_ALG_HANDLE hAlg = nullptr;
    BCRYPT_KEY_HANDLE hKey = nullptr;
    bool ok = false;

    if (BCryptOpenAlgorithmProvider(&hAlg, BCRYPT_AES_ALGORITHM, nullptr, 0) == 0 &&
        BCryptSetProperty(hAlg, BCRYPT_CHAINING_MODE,
                (PUCHAR)BCRYPT_CHAIN_MODE_CBC,
                sizeof(BCRYPT_CHAIN_MODE_CBC), 0) == 0 &&
        BCryptGenerateSymmetricKey(hAlg, &hKey, nullptr, 0, key, sizeof(key), 0) == 0) {
        out.resize(ctLen);
        ULONG outLen = 0;
        if (BCryptDecrypt(hKey, const_cast<PUCHAR>(ct), ctLen, nullptr, iv, sizeof(iv),
                out.data(), static_cast<ULONG>(out.size()), &outLen,
                BCRYPT_BLOCK_PADDING) == 0) {
            out.resize(outLen);
            ok = true;
        }
    }

    if (hKey) BCryptDestroyKey(hKey);
    if (hAlg) BCryptCloseAlgorithmProvider(hAlg, 0);
    SecureZeroMemory(key, sizeof(key));
    if (!ok) out.clear();
    return ok;
}

// Extracts a resource, decrypts it in memory and only then writes the plaintext
// to disk. `magic0/magic1` validate the file type after decryption ("MZ" for a
// PE DLL, "PK" for a JAR) so a wrong key or damaged payload is rejected.
static bool ExtractDecryptedResource(int resId, const std::wstring& outPath,
        unsigned char magic0, unsigned char magic1) {
    HRSRC res = FindResourceW(g_hInst, MAKEINTRESOURCEW(resId), RT_RCDATA);
    if (!res) return false;
    DWORD size = SizeofResource(g_hInst, res);
    if (size == 0) return false;
    HGLOBAL data = LoadResource(g_hInst, res);
    if (!data) return false;
    const void* bytes = LockResource(data);
    if (!bytes) return false;

    std::vector<unsigned char> plain;
    if (!DecryptPayload(static_cast<const unsigned char*>(bytes), size, plain)) {
        return false;
    }
    if (plain.size() < 2 || plain[0] != magic0 || plain[1] != magic1) {
        SecureZeroMemory(plain.data(), plain.size());
        return false;
    }

    std::ofstream out(fs::path(outPath), std::ios::binary | std::ios::trunc);
    if (!out.is_open()) {
        SecureZeroMemory(plain.data(), plain.size());
        return false;
    }
    out.write(reinterpret_cast<const char*>(plain.data()),
              static_cast<std::streamsize>(plain.size()));
    out.close();
    bool written = out.good() || fs::file_size(outPath) == plain.size();

    // Do not leave the decrypted payload lying around in this process's heap.
    SecureZeroMemory(plain.data(), plain.size());
    return written;
}

// Copies a resource verbatim. Used for the JAR, which stays AES-encrypted on
// disk: the loader decrypts it in memory, so no plaintext jar is ever written.
static bool ExtractResourceToFile(int resId, const std::wstring& outPath) {
    HRSRC res = FindResourceW(g_hInst, MAKEINTRESOURCEW(resId), RT_RCDATA);
    if (!res) return false;
    DWORD size = SizeofResource(g_hInst, res);
    if (size == 0) return false;
    HGLOBAL data = LoadResource(g_hInst, res);
    if (!data) return false;
    const void* bytes = LockResource(data);
    if (!bytes) return false;

    std::ofstream out(fs::path(outPath), std::ios::binary | std::ios::trunc);
    if (!out.is_open()) return false;
    out.write(static_cast<const char*>(bytes), static_cast<std::streamsize>(size));
    out.close();
    return out.good() || fs::file_size(outPath) == size;
}

// Random 16-hex tag for the decrypted jar name, so a fixed filename cannot be
// assumed by an external tool watching the runtime folder.
static std::wstring RandomTag() {
    unsigned long long v = GetTickCount64()
            ^ (static_cast<unsigned long long>(GetCurrentProcessId()) << 32)
            ^ static_cast<unsigned long long>(GetCurrentThreadId())
            ^ static_cast<unsigned long long>(reinterpret_cast<uintptr_t>(&v));
    const wchar_t* hex = L"0123456789abcdef";
    std::wstring s(16, L'0');
    for (int i = 15; i >= 0; --i) {
        s[i] = hex[v & 0xF];
        v >>= 4;
    }
    return s;
}

// Work files live next to the injector, never in %TEMP%: nothing the client
// unpacks, logs or dumps should end up in a system directory where it is easy to
// find and hard to attribute. If that folder is read-only, fall back to a
// per-user folder that is still outside %TEMP%.
static std::wstring MakeWorkDir() {
    std::error_code ec;
    fs::path dir = fs::path(GetExeDir()) / (L"eucaliptus_runtime_" + std::to_wstring(GetCurrentProcessId()));
    fs::create_directories(dir, ec);
    if (ec) {
        wchar_t local[MAX_PATH] = {};
        DWORD n = GetEnvironmentVariableW(L"LOCALAPPDATA", local, MAX_PATH);
        if (n == 0 || n >= MAX_PATH) return L"";
        dir = fs::path(local) / L"Eucaliptus" / (L"eucaliptus_runtime_" + std::to_wstring(GetCurrentProcessId()));
        ec.clear();
        fs::create_directories(dir, ec);
        if (ec) return L"";
    }
    return dir.wstring();
}

static void CleanupOldWorkDirs(const std::wstring& current) {
    // Remove previous work directories left next to the injector. %TEMP% is never
    // scanned or touched.
    fs::path base = fs::path(GetExeDir());
    std::error_code ec;
    for (const auto& e : fs::directory_iterator(base, ec)) {
        if (ec) break;
        if (!e.is_directory()) continue;
        std::wstring name = e.path().filename().wstring();
        if (name.rfind(L"eucaliptus_runtime_", 0) != 0) continue;
        if (e.path().wstring() == current) continue;
        std::error_code ec2;
        fs::remove_all(e.path(), ec2);
    }
}

// ─── status (single-line, bottom of card) ───────────────────────────────────
static std::wstring g_statusText = L"Inicjalizacja...";

static void SetStatus(const std::wstring& msg) {
    g_statusText = msg;
    if (g_hStatus) SetWindowTextW(g_hStatus, msg.c_str());
}

// ─── path helpers ────────────────────────────────────────────────────────────
static std::wstring GetExeDir() {
    wchar_t buf[MAX_PATH] = {};
    GetModuleFileNameW(nullptr, buf, MAX_PATH);
    return fs::path(buf).parent_path().wstring();
}

static std::wstring FindJarFile() {
    std::wstring exeDir = GetExeDir();
    std::vector<fs::path> searchDirs = {
        fs::path(exeDir),
        fs::path(exeDir).parent_path() / L"build" / L"libs"
    };
    for (const auto& dir : searchDirs) {
        if (!fs::exists(dir) || !fs::is_directory(dir)) continue;
        for (const auto& entry : fs::directory_iterator(dir)) {
            if (!entry.is_regular_file()) continue;
            std::wstring name = entry.path().filename().wstring();
            if (name.ends_with(L".jar") &&
                name.find(L"sources")   == std::wstring::npos &&
                name.find(L"obf-named") == std::wstring::npos &&
                name.find(L"dev")       == std::wstring::npos) {
                return entry.path().wstring();
            }
        }
    }
    wchar_t fileBuf[MAX_PATH] = {};
    OPENFILENAMEW ofn = {};
    ofn.lStructSize = sizeof(ofn);
    ofn.lpstrFilter = L"Mod JAR (*.jar)\0*.jar\0All Files\0*.*\0";
    ofn.lpstrFile   = fileBuf;
    ofn.nMaxFile    = MAX_PATH;
    ofn.lpstrTitle  = L"Wybierz plik .jar (Eucaliptus Client)";
    ofn.Flags       = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST;
    if (GetOpenFileNameW(&ofn)) return std::wstring(fileBuf);
    return L"";
}

// ─── rounded corners ────────────────────────────────────────────────────────
// Windows 11 asks DWM for native (anti-aliased) rounded corners. Older Windows
// has no such attribute, so fall back to clipping the window to a rounded
// region. The region path is intentionally skipped when DWM accepted the
// request, otherwise its hard clip would sit on top of the smooth DWM curve.
static void ApplyRoundedCorners(HWND hwnd, int w, int h) {
    typedef HRESULT (WINAPI *PfnDwmSetWindowAttribute)(HWND, DWORD, LPCVOID, DWORD);
    bool rounded = false;

    if (HMODULE dwm = LoadLibraryW(L"dwmapi.dll")) {
        auto setAttr = (PfnDwmSetWindowAttribute)GetProcAddress(dwm, "DwmSetWindowAttribute");
        if (setAttr) {
            const DWORD DWMWA_WINDOW_CORNER_PREFERENCE = 33;  // Windows 11 22000+
            const int   DWMWCP_ROUND = 2;
            if (SUCCEEDED(setAttr(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE,
                                  &DWMWCP_ROUND, sizeof(DWMWCP_ROUND)))) {
                rounded = true;
            }
        }
    }

    if (!rounded) {
        const int d = 28;  // corner diameter
        HRGN rgn = CreateRoundRectRgn(0, 0, w + 1, h + 1, d, d);
        if (rgn) SetWindowRgn(hwnd, rgn, TRUE);  // window now owns the region
    }
}

// ─── Minecraft process detection ────────────────────────────────────────────
static bool HasMinecraftModules(DWORD pid) {
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, pid);
    if (snap == INVALID_HANDLE_VALUE) return false;
    MODULEENTRY32W me = {}; me.dwSize = sizeof(me);
    bool glfw = false, lwjgl = false;
    if (Module32FirstW(snap, &me)) {
        do {
            const wchar_t* n = me.szModule;
            if (_wcsicmp(n, L"glfw.dll") == 0) glfw = true;
            if (wcsstr(n, L"lwjgl") != nullptr)  lwjgl = true;
            if (glfw && lwjgl) break;
        } while (Module32NextW(snap, &me));
    }
    CloseHandle(snap);
    return glfw || lwjgl;
}

static SIZE_T WorkingSetOf(DWORD pid) {
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (!h) return 0;
    PROCESS_MEMORY_COUNTERS pmc = {};
    SIZE_T ws = 0;
    if (K32GetProcessMemoryInfo(h, &pmc, sizeof(pmc))) ws = pmc.WorkingSetSize;
    CloseHandle(h);
    return ws;
}

static DWORD FindMinecraftPid() {
    HANDLE snap = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snap == INVALID_HANDLE_VALUE) return 0;
    DWORD selfPid = GetCurrentProcessId(), best = 0;
    SIZE_T bestWs = 0;
    PROCESSENTRY32W pe = {}; pe.dwSize = sizeof(pe);
    if (Process32FirstW(snap, &pe)) {
        do {
            if (pe.th32ProcessID == selfPid || pe.th32ProcessID == 0) continue;
            if (_wcsicmp(pe.szExeFile, L"javaw.exe") != 0 &&
                _wcsicmp(pe.szExeFile, L"java.exe")  != 0) continue;
            if (!HasMinecraftModules(pe.th32ProcessID)) continue;
            SIZE_T ws = WorkingSetOf(pe.th32ProcessID);
            if (best == 0 || ws > bestWs) { best = pe.th32ProcessID; bestWs = ws; }
        } while (Process32NextW(snap, &pe));
    }
    CloseHandle(snap);
    return best;
}

// ─── DLL injection ──────────────────────────────────────────────────────────
static bool InjectDll(DWORD pid, const std::wstring& dllPath) {
    HANDLE hProc = OpenProcess(
        PROCESS_CREATE_THREAD | PROCESS_VM_OPERATION | PROCESS_VM_WRITE |
        PROCESS_VM_READ | PROCESS_QUERY_INFORMATION, FALSE, pid);
    if (!hProc) return false;
    size_t size = (dllPath.size() + 1) * sizeof(wchar_t);
    LPVOID mem = VirtualAllocEx(hProc, nullptr, size, MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (!mem) { CloseHandle(hProc); return false; }
    if (!WriteProcessMemory(hProc, mem, dllPath.c_str(), size, nullptr)) {
        VirtualFreeEx(hProc, mem, 0, MEM_RELEASE); CloseHandle(hProc); return false;
    }
    HMODULE hK32   = GetModuleHandleW(L"kernel32.dll");
    auto    loadLib = (LPTHREAD_START_ROUTINE)GetProcAddress(hK32, "LoadLibraryW");
    HANDLE  hT     = CreateRemoteThread(hProc, nullptr, 0, loadLib, mem, 0, nullptr);
    if (!hT) { VirtualFreeEx(hProc, mem, 0, MEM_RELEASE); CloseHandle(hProc); return false; }
    WaitForSingleObject(hT, 5000);
    CloseHandle(hT);
    VirtualFreeEx(hProc, mem, 0, MEM_RELEASE);
    CloseHandle(hProc);
    return true;
}

// ─── injection thread ───────────────────────────────────────────────────────
static DWORD WINAPI AutoInjectThread(LPVOID) {
    Sleep(200);
    SetStatus(L"Rozpakowywanie...");

    std::wstring workDir = MakeWorkDir();
    if (workDir.empty()) { SetStatus(L"[!] Blad tworzenia katalogu roboczego."); return 1; }
    CleanupOldWorkDirs(workDir);
    // Keep the runtime folder out of a casual Explorer listing.
    SetFileAttributesW(workDir.c_str(), FILE_ATTRIBUTE_HIDDEN);

    std::wstring dllPath = workDir + L"\\eucaliptus_loader.dll";
    // Random, non-"jar" name: the file holds only EUC1 ciphertext, and the loader
    // reads it by path from eucaliptus_jar_path.txt. A .jar extension would be a
    // giveaway to a file scanner for no benefit.
    std::wstring jarPath = workDir + L"\\" + RandomTag() + L".bin";

    // The loader DLL has to exist as a real PE image for LoadLibrary, so it is
    // written decrypted. The client jar never is: its resource is already
    // AES-encrypted and is copied verbatim (still EUC1 ciphertext), then decrypted
    // only inside the game process. A file monitor never sees a plaintext jar.
    bool haveDll = ExtractDecryptedResource(IDR_LOADER_DLL, dllPath, 'M', 'Z');
    bool haveJar = ExtractResourceToFile(IDR_CLIENT_JAR, jarPath);
    if (haveDll) SetFileAttributesW(dllPath.c_str(), FILE_ATTRIBUTE_HIDDEN);
    if (haveJar) SetFileAttributesW(jarPath.c_str(), FILE_ATTRIBUTE_HIDDEN);

    if (!haveDll) {
        std::wstring diskDll = GetExeDir() + L"\\eucaliptus_loader.dll";
        std::error_code ec;
        if (fs::exists(diskDll)) {
            fs::copy_file(diskDll, dllPath, fs::copy_options::overwrite_existing, ec);
            haveDll = !ec;
        }
    }
    if (!haveDll) { SetStatus(L"[!] Brak eucaliptus_loader.dll."); return 1; }

    if (!haveJar) {
        std::wstring picked = FindJarFile();
        if (picked.empty()) { SetStatus(L"[!] Nie wybrano pliku .jar."); return 1; }
        jarPath = picked;
    }

    std::wstring cfgPath = workDir + L"\\eucaliptus_jar_path.txt";
    {
        std::ofstream out{fs::path(cfgPath)};
        int len = WideCharToMultiByte(CP_UTF8, 0, jarPath.c_str(), -1, nullptr, 0, nullptr, nullptr);
        std::string utf8(len - 1, '\0');
        WideCharToMultiByte(CP_UTF8, 0, jarPath.c_str(), -1, utf8.data(), len, nullptr, nullptr);
        out << utf8;
    }
    SetFileAttributesW(cfgPath.c_str(), FILE_ATTRIBUTE_HIDDEN);

    SetStatus(L"Szukanie Minecraft...");
    DWORD pid = 0;
    for (int i = 0; i < 30; ++i) {
        pid = FindMinecraftPid();
        if (pid != 0) break;
        Sleep(500);
    }
    if (pid == 0) { SetStatus(L"[!] Uruchom najpierw Minecraft."); return 1; }

    SetStatus(L"Wstrzykiwanie (PID " + std::to_wstring(pid) + L")...");
    if (InjectDll(pid, dllPath)) {
        SetStatus(L"Zaladowano pomyslnie.");
        // Trigger a repaint so the status text colour updates, let the message
        // stay readable for a moment, then close the window. DestroyWindow must
        // run on the window's own thread, so post it instead of calling it here.
        if (g_hWnd) {
            InvalidateRect(g_hWnd, nullptr, FALSE);
            Sleep(1400);
            PostMessageW(g_hWnd, WM_CLOSE, 0, 0);
        }
    } else {
        SetStatus(L"[!] Blad — uruchom jako Administrator.");
        // On failure the window stays open so the reason can be read.
        if (g_hWnd) InvalidateRect(g_hWnd, nullptr, FALSE);
    }
    return 0;
}

// ─────────────────────────────────────────────────────────────────────────────
//  Drawing helpers
// ─────────────────────────────────────────────────────────────────────────────

// Draws the stylised V-logo in the centre of the window.
// Shape: two outer "wings" that angle inward and meet at a bottom tip,
// with a small inner triangular notch so it looks like the reference image.
static void DrawVLogo(HDC hdc, int cx, int cy) {
    // All coordinates are relative to (cx, cy) = logo centre-baseline.
    // The logo spans roughly 80 px wide, 48 px tall.
    // Outer outline (clockwise from top-left corner):
    //   TL(-40,-48)  TL-inner(-18,-20)  tip(0,0)  TR-inner(18,-20)  TR(40,-48)
    //   -- then back across the top via the notch --
    //   top-right-notch(28,-48)  inner-top-right(14,-28)  inner-top-left(-14,-28)  top-left-notch(-28,-48)
    // This gives the characteristic "V with a gap at the top centre".

    // Scale factor so we can tune easily:
    const float S = 1.0f;
    auto px = [&](float dx) { return (int)(cx + dx * S); };
    auto py = [&](float dy) { return (int)(cy + dy * S); };

    // Outer V polygon (the two thick wedge-shaped legs):
    // Left leg
    POINT left[] = {
        { px(-42), py(-50) },   // outer-top-left
        { px(-26), py(-50) },   // inner-top-left (gap edge)
        { px(  0), py( -4) },   // tip bottom
        { px(-16), py(-50) },   // right side of left leg top
        { px(-42), py(-50) },
    };

    // Right leg
    POINT right[] = {
        { px( 26), py(-50) },   // inner-top-right (gap edge)
        { px( 42), py(-50) },   // outer-top-right
        { px( 42), py(-50) },
        { px( 16), py(-50) },   // left side of right leg top
        { px(  0), py( -4) },   // tip bottom
    };

    // We draw as one filled polygon + a filled triangle notch erased from centre.
    // Simpler: draw the two legs as separate filled trapezoids, leaving the top-centre gap.

    HBRUSH whiteBrush = CreateSolidBrush(FG);
    HBRUSH oldBrush   = (HBRUSH)SelectObject(hdc, whiteBrush);
    HPEN   noPen      = (HPEN)GetStockObject(NULL_PEN);
    HPEN   oldPen     = (HPEN)SelectObject(hdc, noPen);

    // Left leg — 4-point trapezoid
    POINT ll[4] = {
        { px(-42), py(-50) },
        { px(-16), py(-50) },
        { px(  0), py( -4) },
        { px(-42), py( -4) },   // needed to close, but we clip with a narrow left side
    };
    // Actually draw as a triangle for the leg shape:
    // outer-top-left → inner-top-left → tip
    POINT leg_l[3] = {
        { px(-42), py(-50) },
        { px(-16), py(-50) },
        { px(  0), py( -2) },
    };
    Polygon(hdc, leg_l, 3);

    // Right leg
    POINT leg_r[3] = {
        { px( 16), py(-50) },
        { px( 42), py(-50) },
        { px(  0), py( -2) },
    };
    Polygon(hdc, leg_r, 3);

    // Top-centre triangular cut between the two legs (erase with BG):
    SelectObject(hdc, oldBrush);
    DeleteObject(whiteBrush);
    HBRUSH bgBrush = CreateSolidBrush(BG);
    SelectObject(hdc, bgBrush);

    POINT cut[3] = {
        { px(-16), py(-50) },
        { px( 16), py(-50) },
        { px(  0), py(-16) },
    };
    Polygon(hdc, cut, 3);

    SelectObject(hdc, oldBrush);
    SelectObject(hdc, oldPen);
    DeleteObject(bgBrush);
}

// Draws a thin horizontal white line centred below the logo.
static void DrawDivider(HDC hdc, int cx, int lineY) {
    int halfW = 100;
    HPEN pen    = CreatePen(PS_SOLID, 1, FG);
    HPEN oldPen = (HPEN)SelectObject(hdc, pen);
    MoveToEx(hdc, cx - halfW, lineY, nullptr);
    LineTo  (hdc, cx + halfW, lineY);
    SelectObject(hdc, oldPen);
    DeleteObject(pen);
}

// ─── window procedure ───────────────────────────────────────────────────────
static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {

    case WM_CREATE: {
        g_hWnd = hwnd;

        // Round the card. On Windows 11 this is smooth (DWM); elsewhere a region.
        ApplyRoundedCorners(hwnd, WIN_W, WIN_H);

        // Status text — tiny grey label near the bottom.
        HFONT hFont = CreateFontW(
            12, 0, 0, 0, FW_LIGHT, FALSE, FALSE, FALSE,
            DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
            CLEARTYPE_QUALITY, DEFAULT_PITCH | FF_DONTCARE, L"Segoe UI");

        // Horizontally centred, 1 line, 24 px above bottom edge.
        g_hStatus = CreateWindowW(L"STATIC", g_statusText.c_str(),
            WS_CHILD | WS_VISIBLE | SS_CENTER,
            20, WIN_H - 36, WIN_W - 40, 20,
            hwnd, nullptr, nullptr, nullptr);
        SendMessageW(g_hStatus, WM_SETFONT, (WPARAM)hFont, TRUE);

        // Drag the window by clicking anywhere (borderless).
        // The inject thread starts immediately.
        HANDLE t = CreateThread(nullptr, 0, AutoInjectThread, nullptr, 0, nullptr);
        if (t) CloseHandle(t);
        break;
    }

    case WM_PAINT: {
        PAINTSTRUCT ps;
        HDC hdc = BeginPaint(hwnd, &ps);

        RECT rc; GetClientRect(hwnd, &rc);

        // Fill background.
        FillRect(hdc, &rc, g_hBgBrush);

        int cx = (rc.right  - rc.left) / 2;
        int cy = (rc.bottom - rc.top)  / 2;

        // Logo centred in the upper 60 % of the card.
        int logoBaseline = cy - 20;   // move logo a bit above centre
        DrawVLogo(hdc, cx, logoBaseline);

        // Divider line ~18 px below the logo bottom.
        int lineY = logoBaseline + 18;
        DrawDivider(hdc, cx, lineY);

        EndPaint(hwnd, &ps);
        break;
    }

    // Transparent background for the STATIC status control.
    case WM_CTLCOLORSTATIC: {
        HDC hdcCtrl = (HDC)wp;
        SetTextColor(hdcCtrl, FGST);
        SetBkColor  (hdcCtrl, BG);
        return (LRESULT)g_hBgBrush;
    }

    // Remove the resize frame (kept in the window style only so DWM rounds the
    // card and draws its shadow on Windows 11). The client area fills the window.
    case WM_NCCALCSIZE:
        if (wp) return 0;
        break;

    // Allow dragging the borderless window by clicking anywhere, and never show
    // resize cursors (the frame was reduced to nothing above).
    case WM_NCHITTEST: {
        LRESULT hit = DefWindowProcW(hwnd, msg, wp, lp);
        switch (hit) {
        case HTCLIENT:
        case HTLEFT: case HTRIGHT: case HTTOP: case HTBOTTOM:
        case HTTOPLEFT: case HTTOPRIGHT: case HTBOTTOMLEFT: case HTBOTTOMRIGHT:
            return HTCAPTION;
        default:
            return hit;
        }
    }

    // Close on Alt+F4 or right-click -> Close (no system menu, so just Escape).
    case WM_KEYDOWN:
        if (wp == VK_ESCAPE) DestroyWindow(hwnd);
        break;

    case WM_DESTROY:
        PostQuitMessage(0);
        break;

    default:
        return DefWindowProcW(hwnd, msg, wp, lp);
    }
    return 0;
}

// ─── entry point ────────────────────────────────────────────────────────────
int WINAPI wWinMain(HINSTANCE hInst, HINSTANCE, LPWSTR, int nCmdShow) {
    g_hInst   = hInst;
    g_hBgBrush = CreateSolidBrush(BG);

    WNDCLASSW wc      = {};
    wc.lpfnWndProc    = WndProc;
    wc.hInstance      = hInst;
    wc.lpszClassName  = L"EucaliptusInjectorWnd";
    wc.hbrBackground  = g_hBgBrush;
    wc.hCursor        = LoadCursorW(nullptr, IDC_ARROW);
    wc.style          = CS_HREDRAW | CS_VREDRAW;
    RegisterClassW(&wc);

    // Centre window on screen.
    int screenW = GetSystemMetrics(SM_CXSCREEN);
    int screenH = GetSystemMetrics(SM_CYSCREEN);
    int posX    = (screenW - WIN_W) / 2;
    int posY    = (screenH - WIN_H) / 2;

    HWND hwnd = CreateWindowExW(
        WS_EX_APPWINDOW,
        wc.lpszClassName,
        L"Eucaliptus",          // title bar hidden — no caption is drawn
        WS_POPUP | WS_THICKFRAME, // thickframe (stripped in WM_NCCALCSIZE) lets
                                  // DWM round the card and draw its shadow on Win11
        posX, posY, WIN_W, WIN_H,
        nullptr, nullptr, hInst, nullptr);

    ShowWindow(hwnd, nCmdShow);
    UpdateWindow(hwnd);

    MSG msg;
    while (GetMessageW(&msg, nullptr, 0, 0)) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }

    DeleteObject(g_hBgBrush);
    return 0;
}
