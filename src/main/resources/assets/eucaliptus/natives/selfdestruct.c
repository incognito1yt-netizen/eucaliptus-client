#include <windows.h>
#include <stdio.h>
#include <stdbool.h>

#define STATUS_INFO_LENGTH_MISMATCH ((LONG)0xC0000004L)
#define SystemHandleInformation 16

typedef struct _SYSTEM_HANDLE_TABLE_ENTRY_INFO {
    USHORT UniqueProcessId;
    USHORT CreatorBackTraceIndex;
    UCHAR ObjectTypeIndex;
    UCHAR HandleAttributes;
    USHORT HandleValue;
    PVOID Object;
    ULONG GrantedAccess;
} SYSTEM_HANDLE_TABLE_ENTRY_INFO, *PSYSTEM_HANDLE_TABLE_ENTRY_INFO;

typedef struct _MY_SYSTEM_HANDLE_INFORMATION {
    ULONG NumberOfHandles;
    SYSTEM_HANDLE_TABLE_ENTRY_INFO Handles[1];
} MY_SYSTEM_HANDLE_INFORMATION, *PMY_SYSTEM_HANDLE_INFORMATION;

typedef LONG (NTAPI *pfnNtQuerySystemInformation)(
    ULONG SystemInformationClass,
    PVOID SystemInformation,
    ULONG SystemInformationLength,
    PULONG ReturnLength
);

__declspec(dllexport) BOOL UnlockAndForceDeleteW(LPCWSTR filePath);
__declspec(dllexport) BOOL ForceDeleteSelfW(LPCWSTR targetPath);

static pfnNtQuerySystemInformation GetNtQuerySystemInformation(void) {
    HMODULE hNtDll = GetModuleHandleW(L"ntdll.dll");
    if (!hNtDll) return NULL;
    return (pfnNtQuerySystemInformation)GetProcAddress(hNtDll, "NtQuerySystemInformation");
}

static BOOL CloseMatchingHandlesInProcess(DWORD pid, LPCWSTR targetPath) {
    pfnNtQuerySystemInformation NtQSI = GetNtQuerySystemInformation();
    if (!NtQSI) return FALSE;

    ULONG bufferSize = 1 << 20; // 1 MB
    PMY_SYSTEM_HANDLE_INFORMATION pHandleInfo = NULL;
    LONG status;

    for (int retry = 0; retry < 5; ++retry) {
        pHandleInfo = (PMY_SYSTEM_HANDLE_INFORMATION)malloc(bufferSize);
        if (!pHandleInfo) return FALSE;

        ULONG returnLength = 0;
        status = NtQSI(SystemHandleInformation, pHandleInfo, bufferSize, &returnLength);
        if (status == STATUS_INFO_LENGTH_MISMATCH) {
            free(pHandleInfo);
            bufferSize = returnLength > bufferSize ? returnLength * 2 : bufferSize * 2;
        } else if (status >= 0) {
            break;
        } else {
            free(pHandleInfo);
            return FALSE;
        }
    }

    if (status < 0 || !pHandleInfo) {
        if (pHandleInfo) free(pHandleInfo);
        return FALSE;
    }

    HANDLE hProcess = OpenProcess(PROCESS_DUP_HANDLE, FALSE, pid);
    if (!hProcess) {
        free(pHandleInfo);
        return FALSE;
    }

    WCHAR targetLower[MAX_PATH];
    wcsncpy(targetLower, targetPath, MAX_PATH - 1);
    targetLower[MAX_PATH - 1] = L'\0';
    _wcslwr(targetLower);

    WCHAR nameBuf[MAX_PATH * 2];

    for (ULONG i = 0; i < pHandleInfo->NumberOfHandles; i++) {
        if (pHandleInfo->Handles[i].UniqueProcessId != (USHORT)pid) continue;

        HANDLE hSource = (HANDLE)(ULONG_PTR)pHandleInfo->Handles[i].HandleValue;
        HANDLE hDup = NULL;

        if (DuplicateHandle(hProcess, hSource, GetCurrentProcess(), &hDup, 0, FALSE, DUPLICATE_SAME_ACCESS)) {
            if (GetFileType(hDup) == FILE_TYPE_DISK) {
                DWORD len = GetFinalPathNameByHandleW(hDup, nameBuf, MAX_PATH * 2, FILE_NAME_NORMALIZED);
                if (len > 0 && len < MAX_PATH * 2) {
                    nameBuf[len] = L'\0';
                    _wcslwr(nameBuf);

                    LPCWSTR cmp = wcsstr(nameBuf, L"\\\\?\\");
                    if (cmp) cmp += 4;
                    else cmp = nameBuf;

                    LPCWSTR targetCmp = wcsstr(targetLower, L"\\\\?\\");
                    if (targetCmp) targetCmp += 4;
                    else targetCmp = targetLower;

                    if (wcscmp(cmp, targetCmp) == 0 || wcsstr(cmp, targetCmp) != NULL) {
                        CloseHandle(hDup);
                        hDup = NULL;

                        // Force-close the handle in the JVM process
                        HANDLE hClose = NULL;
                        DuplicateHandle(hProcess, hSource, GetCurrentProcess(), &hClose, 0, FALSE, DUPLICATE_CLOSE_SOURCE);
                        if (hClose) CloseHandle(hClose);
                        continue;
                    }
                }
            }
            if (hDup) CloseHandle(hDup);
        }
    }

    CloseHandle(hProcess);
    free(pHandleInfo);
    return TRUE;
}

__declspec(dllexport) BOOL UnlockAndForceDeleteW(LPCWSTR filePath) {
    if (!filePath || !filePath[0]) return FALSE;

    // 1. Normal attribute
    SetFileAttributesW(filePath, FILE_ATTRIBUTE_NORMAL);
    if (DeleteFileW(filePath)) return TRUE;

    // 2. Close file handles in our own JVM process
    DWORD currentPid = GetCurrentProcessId();
    CloseMatchingHandlesInProcess(currentPid, filePath);

    Sleep(15);

    // 3. Try standard delete again
    if (DeleteFileW(filePath)) return TRUE;

    // 4. Force POSIX delete semantics via FileDispositionInfo
    HANDLE hFile = CreateFileW(filePath, DELETE,
                               FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE,
                               NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hFile != INVALID_HANDLE_VALUE) {
        FILE_DISPOSITION_INFO disp;
        disp.DeleteFile = TRUE;
        SetFileInformationByHandle(hFile, FileDispositionInfo, &disp, sizeof(disp));
        CloseHandle(hFile);
    }

    if (GetFileAttributesW(filePath) == INVALID_FILE_ATTRIBUTES && GetLastError() == ERROR_FILE_NOT_FOUND) {
        return TRUE;
    }

    return DeleteFileW(filePath);
}

__declspec(dllexport) BOOL ForceDeleteSelfW(LPCWSTR targetPath) {
    return UnlockAndForceDeleteW(targetPath);
}

BOOL WINAPI DllMain(HINSTANCE hinstDLL, DWORD fdwReason, LPVOID lpReserved) {
    return TRUE;
}
