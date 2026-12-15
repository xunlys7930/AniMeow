# Cargo can hard-link an executable that inherited Low integrity from the workspace.
# WebView2 cannot initialize normally in that process. Only replace the local EXE.
$ErrorActionPreference = 'Stop'
$exe = (Get-Item -LiteralPath "$PSScriptRoot\..\target\release\animeow-studio.exe").FullName
Add-Type @'
using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

public static class StudioOutput {
    const uint Label = 0x10; // LABEL_SECURITY_INFORMATION
    [StructLayout(LayoutKind.Sequential)]
    struct Attributes { public int size; public IntPtr descriptor; public int inherit; }

    [DllImport("advapi32.dll", CharSet=CharSet.Unicode)]
    static extern int GetNamedSecurityInfo(string path, int type, uint info, IntPtr owner,
        IntPtr group, IntPtr dacl, IntPtr sacl, out IntPtr descriptor);
    [DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern bool ConvertSecurityDescriptorToStringSecurityDescriptor(IntPtr descriptor,
        int revision, uint info, out IntPtr text, IntPtr length);
    [DllImport("advapi32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern bool ConvertStringSecurityDescriptorToSecurityDescriptor(string text,
        int revision, out IntPtr descriptor, IntPtr length);
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern SafeFileHandle CreateFile(string path, uint access, int share,
        ref Attributes attributes, int disposition, int flags, IntPtr template);
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, SetLastError=true)]
    static extern bool MoveFileEx(string from, string to, int flags);

    public static bool IsLow(string path) {
        IntPtr sd, text = IntPtr.Zero, none = IntPtr.Zero;
        int error = GetNamedSecurityInfo(path, 1, Label, none, none, none, none, out sd);
        if (error != 0) throw new Win32Exception(error);
        try {
            if (!ConvertSecurityDescriptorToStringSecurityDescriptor(sd, 1, Label, out text, none))
                throw new Win32Exception();
            string label = Marshal.PtrToStringUni(text);
            return label.Contains(";;;LW)") || label.Contains(";;;S-1-16-4096)");
        } finally {
            Marshal.FreeHGlobal(text);
            Marshal.FreeHGlobal(sd);
        }
    }

    public static void Repair(string path) {
        // Set the label at creation. Changing an existing label may require elevation.
        var attr = new Attributes { size = Marshal.SizeOf(typeof(Attributes)) };
        if (!ConvertStringSecurityDescriptorToSecurityDescriptor("S:(ML;;NW;;;ME)", 1,
            out attr.descriptor, IntPtr.Zero)) throw new Win32Exception();
        string temp = path + "." + Guid.NewGuid().ToString("N");
        bool created = false;
        try {
            using (var input = File.OpenRead(path))
            using (var handle = CreateFile(temp, 0x40000000, 0, ref attr, 1, 128, IntPtr.Zero)) {
                if (handle.IsInvalid) throw new Win32Exception();
                created = true;
                using (var output = new FileStream(handle, FileAccess.Write)) input.CopyTo(output);
            }
            if (IsLow(temp)) throw new IOException("Studio output still has low integrity.");
            if (!MoveFileEx(temp, path, 1)) throw new Win32Exception();
            created = false;
        } finally {
            Marshal.FreeHGlobal(attr.descriptor);
            if (created) File.Delete(temp);
        }
    }
}
'@
if ([StudioOutput]::IsLow($exe)) {
    [StudioOutput]::Repair($exe)
    Write-Host 'Restored medium integrity for the local Studio EXE.'
}
