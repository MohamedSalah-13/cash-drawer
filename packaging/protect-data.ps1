<#
Makes Cash Drawer's data folder the cashier cannot rewrite. The installer runs it, as an administrator, on every install
and upgrade; a test runs it on a folder of its own.

  Administrators, SYSTEM   everything
  Users                    read the folder and the settings
                           add lines to the log, but not change, empty or delete it
                           change the three small working files: the lines waiting for the log, and two locks

The settings - the secret number among them - are then changed only by an administrator: the program asks Windows for
one when "Save" is pressed. This protects only against a cashier who uses a standard Windows account; an administrator
account can change anything.

Every file the program writes is made here, because Users may not create files in the folder.

Windows lets every user make folders in %ProgramData%, so a cashier may have made this one first: and then owns it,
which is the right to change its permissions again, or made it a link to another folder, or put links to other files in
it. So the folder is kept only when it is what this script leaves behind: no link, owned by the administrators, and
nobody else allowed more than to read. Anything else is renamed CashDrawer.old-..., a new folder is made in its place,
and the settings and the log are copied from the old one - from plain files only. A folder of 0.2.0 that an
administrator's install made is kept; in it, a file that is a link or somebody else's is renamed in the same way. What
cannot be renamed, because a program has it open, ends the script with an error, which Setup shows.

Exit codes: 0, done. 2, the folder is closed, but settings, a log or lines waiting for it that were there could not be
carried over to it, because they are a link or cannot be read: without its settings the program has no secret number, so
Setup says it. Anything else is an error, and the folder may not be closed.

Version 0.1.0 kept the settings and the log in each user's %APPDATA%\CashDrawer. Its files are copied in when the folder
here has none yet, because the program itself, run by the cashier, cannot write them here. -AdoptFrom names the
installing user's folder. Where that has none, -AdoptFromProfiles names the registry key that lists the computer's
users, and the one who used 0.1.0 last is taken: a cashier with a standard account installs with an administrator's
password, and the installing user is then that administrator, who may never have used it.

  packaging\protect-data.ps1 -Folder C:\ProgramData\CashDrawer
  packaging\protect-data.ps1 -Folder C:\ProgramData\CashDrawer -AdoptFrom C:\Users\Owner\AppData\Roaming\CashDrawer `
      -AdoptFromProfiles 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\ProfileList'
#>
param(
    [Parameter(Mandatory = $true)] [string]$Folder,
    [string]$AdoptFrom = '',
    [string]$AdoptFromProfiles = ''
)

$ErrorActionPreference = 'Stop'

# By SID, not by name: on an Arabic Windows the groups have Arabic names. SY is SYSTEM, BA the administrators, BU the
# users; the folder's own permissions are DataFolder's, below. 0x1200a9 is read. 0x12019d is read and append: read data,
# attributes and extended attributes, synchronize, read the permissions; add data, and write attributes and extended
# attributes, which appending also asks for - not write data, not delete. 0x1301bf is modify.
$readOnly = 'D:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;0x1200a9;;;BU)'
$appendOnly = 'D:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;0x12019d;;;BU)'
$modify = 'D:P(A;;FA;;;SY)(A;;FA;;;BA)(A;;0x1301bf;;;BU)'
$files = [ordered]@{
    'openings.csv'         = $appendOnly
    'openings.pending.csv' = $modify
    'openings.lock'        = $modify
    'tray.lock'            = $modify
    'settings.properties'  = $readOnly
}

# Two kinds of files a cashier may have arranged: another user's 0.1.0 files, read here by an administrator, and what
# already stands at %ProgramData%\CashDrawer, where Windows lets any user make a folder. A check of a path says nothing
# about the next time the path is used, so everything is opened once and the open file is asked what it is: a plain
# file, under no second name (a hard link could be a name of someone else's file), really where the path says - a link
# in any folder on the way leads elsewhere - and whose. Identification: a path led to a pipe does not lend the pipe's
# owner the administrator.
$native = @'
using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Text;
using System.Threading;
using Microsoft.Win32.SafeHandles;

public static class PlainFile {
    [StructLayout(LayoutKind.Sequential)]
    internal struct Info {
        public uint Attributes;
        public System.Runtime.InteropServices.ComTypes.FILETIME Created, Accessed, Written;
        public uint Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    internal static extern SafeFileHandle CreateFileW(string name, uint access, uint share, IntPtr security, uint how, uint flags, IntPtr template);
    [DllImport("kernel32.dll")]
    internal static extern uint GetFileType(SafeFileHandle file);
    [DllImport("kernel32.dll", SetLastError = true)]
    internal static extern bool GetFileInformationByHandle(SafeFileHandle file, out Info info);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern uint GetFinalPathNameByHandleW(SafeFileHandle file, StringBuilder path, uint size, uint flags);

    internal const uint Read = 0x80000000, ReadAttributes = 0x80, OpenExisting = 3;
    internal const uint ShareReadWrite = 3, ShareAll = 7; // without 4, nobody deletes or renames it while it is open
    internal const uint BackupSemantics = 0x02000000, OpenReparsePoint = 0x00200000, Identification = 0x00110000;
    internal const uint IsDirectory = 0x10, IsReparsePoint = 0x400, Disk = 1;

    internal static string FinalPath(SafeFileHandle file) {
        StringBuilder path = new StringBuilder(32768);
        uint length = GetFinalPathNameByHandleW(file, path, (uint) path.Capacity, 0);
        if (length == 0 || length >= path.Capacity) throw new Win32Exception();
        return path.ToString();
    }

    internal static bool Same(string one, string other) {
        return string.Equals(one, other, StringComparison.OrdinalIgnoreCase);
    }

    // The file at root\below, to read; null when there is none. The root itself may be a link, nothing below it.
    public static FileStream Open(string root, string below) {
        string expected;
        using (SafeFileHandle folder = CreateFileW(root, ReadAttributes, ShareAll, IntPtr.Zero, OpenExisting,
                BackupSemantics | Identification, IntPtr.Zero)) {
            if (folder.IsInvalid) return NoneOrThrow(Marshal.GetLastWin32Error());
            expected = FinalPath(folder).TrimEnd('\\') + "\\" + below;
        }
        return OpenAt(Path.Combine(root, below), expected, false);
    }

    // The file at this final path, through no link at all; null when there is none. It may have a second name only if
    // every user may read it already: a cashier can give the log one, and nothing is told by copying it.
    public static FileStream OpenFinal(string path) {
        return OpenAt(path, path, true);
    }

    static FileStream OpenAt(string path, string expected, bool secondNameIfRead) {
        SafeFileHandle file = CreateFileW(path, Read, ShareReadWrite, IntPtr.Zero, OpenExisting,
            OpenReparsePoint | Identification, IntPtr.Zero);
        if (file.IsInvalid) return NoneOrThrow(Marshal.GetLastWin32Error());
        try {
            Info info;
            if (GetFileType(file) != Disk) throw new IOException("not a file: " + expected);
            if (!GetFileInformationByHandle(file, out info)) throw new Win32Exception();
            if ((info.Attributes & (IsDirectory | IsReparsePoint)) != 0 || !Same(FinalPath(file), expected)
                    || (info.Links != 1 && !(secondNameIfRead && Whose.UsersRead(file))))
                throw new IOException("a link, not followed: " + expected);
            return new FileStream(file, FileAccess.Read);
        } catch {
            file.Dispose();
            throw;
        }
    }

    public static DateTime LastWrite(FileStream file) {
        Info info;
        if (!GetFileInformationByHandle(file.SafeFileHandle, out info)) throw new Win32Exception();
        return DateTime.FromFileTimeUtc(((long) info.Written.dwHighDateTime << 32) | (uint) info.Written.dwLowDateTime);
    }

    static FileStream NoneOrThrow(int error) {
        if (error == 2 || error == 3) return null; // no such file, no such folder
        throw new Win32Exception(error);
    }
}

// Who owns an open file or folder, and whom its permissions let do what.
static class Whose {
    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool GetKernelObjectSecurity(SafeFileHandle file, uint what, byte[] security, uint size, out uint needed);
    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool SetKernelObjectSecurity(SafeFileHandle file, uint what, byte[] security);

    const uint Owner = 1, Permissions = 4, ProtectedPermissions = 0x80000000;
    // Read data, attributes and extended attributes, execute, read the permissions, synchronize; generic read, execute.
    const uint Reading = 0x001200A9 | 0x80000000 | 0x20000000;

    static readonly SecurityIdentifier LocalSystem = new SecurityIdentifier("S-1-5-18");
    static readonly SecurityIdentifier Admins = new SecurityIdentifier("S-1-5-32-544");

    // The owner of what the script makes: the administrators. A process that is not elevated - a test's, never the
    // installer's - may name no owner but its own user.
    internal static readonly SecurityIdentifier Keeper =
        new WindowsPrincipal(WindowsIdentity.GetCurrent()).IsInRole(WindowsBuiltInRole.Administrator)
            ? Admins : WindowsIdentity.GetCurrent().User;

    static RawSecurityDescriptor Of(SafeFileHandle file) {
        uint needed;
        GetKernelObjectSecurity(file, Owner | Permissions, null, 0, out needed);
        byte[] security = new byte[needed];
        if (!GetKernelObjectSecurity(file, Owner | Permissions, security, needed, out needed)) throw new Win32Exception();
        return new RawSecurityDescriptor(security, 0);
    }

    static bool Trusted(SecurityIdentifier sid) {
        return LocalSystem.Equals(sid) || Admins.Equals(sid);
    }

    // An owner may always rewrite the permissions, so it must be one who may do anything anyway.
    internal static bool OwnerTrusted(SafeFileHandle file) {
        SecurityIdentifier owner = Of(file).Owner;
        return Trusted(owner) || Keeper.Equals(owner);
    }

    // Nobody but the administrators and SYSTEM may do more than read, in it or in what is made in it.
    internal static bool Closed(SafeFileHandle folder) {
        RawAcl acl = Of(folder).DiscretionaryAcl;
        if (acl == null) return false;
        foreach (GenericAce ace in acl) {
            QualifiedAce entry = ace as QualifiedAce;
            if (entry == null) return false;
            if (entry.AceQualifier == AceQualifier.AccessAllowed && !Trusted(entry.SecurityIdentifier)
                    && ((uint) entry.AccessMask & ~Reading) != 0) return false;
        }
        return true;
    }

    internal static string Say(SafeFileHandle file) {
        return Of(file).GetSddlForm(AccessControlSections.Owner | AccessControlSections.Access);
    }

    internal static bool UsersRead(SafeFileHandle file) {
        RawAcl acl = Of(file).DiscretionaryAcl;
        if (acl == null) return false;
        bool read = false;
        foreach (GenericAce ace in acl) {
            CommonAce entry = ace as CommonAce;
            if (entry == null || entry.IsCallback || entry.AceQualifier != AceQualifier.AccessAllowed) return false;
            if ((entry.AceFlags & AceFlags.InheritOnly) == 0 && (entry.AccessMask & 1) != 0
                    && entry.SecurityIdentifier.IsWellKnown(WellKnownSidType.BuiltinUsersSid)) read = true;
        }
        return read;
    }

    // Replaces the permissions whole, and of this one file or folder: by name they would also be rewritten below it.
    internal static void SetPermissions(SafeFileHandle file, string sddl) {
        if (!SetKernelObjectSecurity(file, Permissions | ProtectedPermissions, Bytes(sddl))) throw new Win32Exception();
    }

    internal static byte[] Bytes(string sddl) {
        RawSecurityDescriptor security = new RawSecurityDescriptor(sddl);
        byte[] bytes = new byte[security.BinaryLength];
        security.GetBinaryForm(bytes, 0);
        return bytes;
    }
}

// The data folder, held open, and its files. What somebody else arranged is never repaired in place: whoever opened it
// beforehand keeps the rights they opened it with, whatever its owner and permissions become. It is renamed, nothing in
// it lost, and a new one is made in its place, closed and owned from its first moment.
public sealed class DataFolder : IDisposable {
    [StructLayout(LayoutKind.Sequential)]
    struct SecurityAttributes {
        public int Length;
        public IntPtr Descriptor;
        public int Inherit;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern bool CreateDirectoryW(string name, IntPtr security);
    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool SetFileInformationByHandle(SafeFileHandle file, int what, byte[] info, int size);

    const uint ReadControl = 0x00020000, WriteDac = 0x00040000, Delete = 0x00010000, ListFolder = 1, Write = 0x40000000;
    const uint CreateNew = 1, ShareRead = 1, NotFollowed = PlainFile.BackupSemantics | PlainFile.OpenReparsePoint
        | PlainFile.Identification;
    const int FileNotFound = 2, AccessDenied = 5, SharingViolation = 32, AlreadyExists = 183;
    const int RenameInfo = 3, DispositionInfo = 4;
    const string AdminsOnly = "D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)", UsersRead = "(A;OICI;0x1200a9;;;BU)";

    readonly string path; // final: no link on the way, as the folder above was when it was opened
    SafeFileHandle handle;

    // Where what stood here before was put; null when it was kept, or there was none, or it was a link.
    public string Aside { get; private set; }

    // Why what stood here was not kept, for whoever runs the script by hand.
    public string Reason { get; private set; }

    public DataFolder(string folder) {
        string above = Path.GetDirectoryName(folder);
        Directory.CreateDirectory(above);
        using (SafeFileHandle parent = PlainFile.CreateFileW(above, PlainFile.ReadAttributes, PlainFile.ShareAll,
                IntPtr.Zero, PlainFile.OpenExisting, PlainFile.BackupSemantics | PlainFile.Identification, IntPtr.Zero)) {
            if (parent.IsInvalid) throw new Win32Exception();
            path = PlainFile.FinalPath(parent).TrimEnd('\\') + "\\" + Path.GetFileName(folder);
        }
        // Somebody may put a folder of theirs here between the rename and the making of ours: it goes the same way.
        for (int attempt = 0; attempt < 10; attempt++) {
            handle = PlainFile.CreateFileW(path, ReadControl | WriteDac | ListFolder, PlainFile.ShareReadWrite, IntPtr.Zero,
                PlainFile.OpenExisting, NotFollowed, IntPtr.Zero);
            int error = Marshal.GetLastWin32Error();
            string reason = handle.IsInvalid ? new Win32Exception(error).Message : NotOurs(handle);
            if (reason == null) {
                // Not elevated, as a test, the process may do nothing in a closed folder while it works on it.
                Whose.SetPermissions(handle, AdminsOnly + UsersRead + "(A;;FA;;;" + Whose.Keeper.Value + ")");
                return;
            }
            bool missing = handle.IsInvalid && error == FileNotFound;
            handle.Dispose();
            if (missing) {
                MakeFolder();
            } else {
                string aside = Rename(path);
                if (Aside == null) Aside = aside;
                if (Reason == null) Reason = reason;
            }
        }
        throw new IOException("Somebody keeps putting another folder in the place of " + path);
    }

    // Why this folder is not the administrators' and closed, as the script makes it; null when it is.
    string NotOurs(SafeFileHandle folder) {
        PlainFile.Info info;
        if (!PlainFile.GetFileInformationByHandle(folder, out info)) throw new Win32Exception();
        if ((info.Attributes & PlainFile.IsDirectory) == 0) return "not a folder";
        if ((info.Attributes & PlainFile.IsReparsePoint) != 0) return "a link";
        string final = PlainFile.FinalPath(folder);
        if (!PlainFile.Same(final, path)) return "really " + final + ", not " + path;
        if (!Whose.OwnerTrusted(folder)) return "somebody else's: " + Whose.Say(folder);
        if (!Whose.Closed(folder)) return "others may write to it: " + Whose.Say(folder);
        return null;
    }

    void MakeFolder() {
        WithSecurity("O:" + Whose.Keeper.Value + AdminsOnly + UsersRead, delegate(IntPtr security) {
            if (!CreateDirectoryW(path, security) && Marshal.GetLastWin32Error() != AlreadyExists) throw new Win32Exception();
        });
    }

    // Keeps the file of this name, with these permissions and no others, and answers true; or answers false when there
    // is none. One that is a link, has a second name or belongs to somebody else is renamed, which says where it went.
    public bool Keep(string name, string permissions, out string aside) {
        aside = null;
        WasLink = false;
        using (SafeFileHandle file = PlainFile.CreateFileW(path + "\\" + name, ReadControl | WriteDac | PlainFile.ReadAttributes,
                PlainFile.ShareAll, IntPtr.Zero, PlainFile.OpenExisting, NotFollowed, IntPtr.Zero)) {
            int error = Marshal.GetLastWin32Error();
            if (!file.IsInvalid) {
                PlainFile.Info info;
                if (!PlainFile.GetFileInformationByHandle(file, out info)) throw new Win32Exception();
                if (PlainFile.GetFileType(file) == PlainFile.Disk && info.Links == 1
                        && (info.Attributes & (PlainFile.IsDirectory | PlainFile.IsReparsePoint)) == 0
                        && PlainFile.Same(PlainFile.FinalPath(file), path + "\\" + name) && Whose.OwnerTrusted(file)) {
                    Whose.SetPermissions(file, permissions);
                    return true;
                }
            } else if (error == FileNotFound) {
                return false;
            } else if (error != AccessDenied) {
                throw new Win32Exception(error);
            }
        }
        aside = Rename(path + "\\" + name);
        WasLink = aside == null;
        return false;
    }

    // Whether the last file Keep put out of the way was a link: what it led to is not looked for.
    public bool WasLink { get; private set; }

    // Puts whatever has this name out of the way.
    public void PutAside(string name) {
        Rename(path + "\\" + name);
    }

    // Takes away a file that was kept and is empty, for one that holds something.
    public void RemoveEmpty(string name) {
        using (SafeFileHandle file = PlainFile.CreateFileW(path + "\\" + name, PlainFile.Read | Delete, 0, IntPtr.Zero,
                PlainFile.OpenExisting, PlainFile.OpenReparsePoint, IntPtr.Zero)) {
            PlainFile.Info info;
            if (file.IsInvalid || !PlainFile.GetFileInformationByHandle(file, out info)) throw new Win32Exception();
            if (info.SizeHigh != 0 || info.SizeLow != 0) throw new IOException("no longer empty: " + name);
            Remove(file);
        }
    }

    static void Remove(SafeFileHandle file) {
        if (!SetFileInformationByHandle(file, DispositionInfo, new byte[] { 1 }, 1)) throw new Win32Exception();
    }

    // Makes the file with what it holds, owned and closed from its first moment; null for an empty one.
    public void Make(string name, string permissions, Stream content) {
        string file = path + "\\" + name;
        WithSecurity("O:" + Whose.Keeper.Value + permissions, delegate(IntPtr security) {
            SafeFileHandle made = PlainFile.CreateFileW(file, Write | Delete, 0, security, CreateNew,
                PlainFile.OpenReparsePoint, IntPtr.Zero);
            if (made.IsInvalid) throw new Win32Exception();
            using (FileStream target = new FileStream(made, FileAccess.Write)) {
                try {
                    if (!PlainFile.Same(PlainFile.FinalPath(made), file)) throw new IOException("made elsewhere: " + file);
                    if (content != null) content.CopyTo(target);
                    target.Flush();
                } catch {
                    Remove(made); // half a file would be taken for the whole one at the next install
                    throw;
                }
            }
        });
    }

    public void Dispose() {
        if (handle.IsClosed) return;
        Whose.SetPermissions(handle, AdminsOnly + UsersRead);
        handle.Dispose();
    }

    // Renames what has this name now, a link and not where it leads, and answers its new final path; null for a link.
    static string Rename(string from) {
        string to = from + ".old-" + Guid.NewGuid().ToString("N").Substring(0, 8);
        byte[] name = Encoding.Unicode.GetBytes(to);
        // FILE_RENAME_INFO: do not replace, no folder to start from, the length of the name, the name.
        int head = 2 * IntPtr.Size + 4;
        byte[] info = new byte[head + name.Length + 2];
        BitConverter.GetBytes(name.Length).CopyTo(info, 2 * IntPtr.Size);
        name.CopyTo(info, head);
        for (int attempt = 0; ; attempt++) {
            using (SafeFileHandle file = PlainFile.CreateFileW(from, Delete | PlainFile.ReadAttributes, PlainFile.ShareAll,
                    IntPtr.Zero, PlainFile.OpenExisting, NotFollowed, IntPtr.Zero)) {
                int error = Marshal.GetLastWin32Error();
                if (file.IsInvalid && error == FileNotFound) return null;
                if (!file.IsInvalid) {
                    PlainFile.Info now;
                    if (!PlainFile.GetFileInformationByHandle(file, out now)) throw new Win32Exception();
                    if (SetFileInformationByHandle(file, RenameInfo, info, info.Length)) {
                        return (now.Attributes & PlainFile.IsReparsePoint) != 0 ? null : to;
                    }
                    error = Marshal.GetLastWin32Error();
                }
                // Open in another program - one the installer is just stopping, or a virus scanner - it cannot be renamed.
                if ((error != AccessDenied && error != SharingViolation) || attempt == 10) {
                    throw new IOException("Not made by an administrator, or a link, and it could not be renamed: " + from
                        + ": " + new Win32Exception(error).Message);
                }
            }
            Thread.Sleep(200);
        }
    }

    static void WithSecurity(string sddl, Action<IntPtr> work) {
        byte[] bytes = Whose.Bytes(sddl);
        GCHandle descriptor = GCHandle.Alloc(bytes, GCHandleType.Pinned);
        SecurityAttributes attributes = new SecurityAttributes();
        attributes.Length = Marshal.SizeOf(typeof(SecurityAttributes));
        attributes.Descriptor = descriptor.AddrOfPinnedObject();
        GCHandle pinned = GCHandle.Alloc(attributes, GCHandleType.Pinned);
        try {
            work(pinned.AddrOfPinnedObject());
        } finally {
            pinned.Free();
            descriptor.Free();
        }
    }
}
'@

# One user's 0.1.0 files, open, and when they were last used: the log's last line, or the settings' last change. Nothing
# when the user has no settings. $Below is the way from $Root to the files, empty or ending in a backslash.
function Open-Adopted([string]$Root, [string]$Below) {
    $settings = $null
    $log = $null
    try {
        $settings = [PlainFile]::Open($Root, $Below + 'settings.properties')
        if (-not $settings) { return }
        $log = [PlainFile]::Open($Root, $Below + 'openings.csv')
        $lastUse = [PlainFile]::LastWrite($settings)
        if ($log) { $lastUse = @($lastUse, [PlainFile]::LastWrite($log)) | Sort-Object | Select-Object -Last 1 }
        [pscustomobject]@{ Settings = $settings; Log = $log; LastUse = $lastUse }
    } catch {
        if ($settings) { $settings.Dispose() }
        if ($log) { $log.Dispose() }
        throw
    }
}

# The 0.1.0 files this computer may take: the installing user's alone, or else every other user's who has some.
function Find-Adopted {
    if ($AdoptFrom) {
        $own = Open-Adopted $AdoptFrom ''
        if ($own) { return $own }
    }
    if (-not $AdoptFromProfiles -or -not (Test-Path -LiteralPath $AdoptFromProfiles)) { return }
    foreach ($key in Get-ChildItem -LiteralPath $AdoptFromProfiles) {
        # People's accounts - this computer's, a domain's or Entra ID's - and not the services'.
        if ($key.PSChildName -notmatch '^S-1-(5-21|12-1)-[\d-]+$') { continue }
        $userHome = [string]$key.GetValue('ProfileImagePath')
        if (-not $userHome) { continue }
        try {
            Open-Adopted $userHome 'AppData\Roaming\CashDrawer\'
        } catch {
            Write-Warning "The 0.1.0 settings in $userHome were passed over: $_"
            $script:passedOver = $true
        }
    }
}

# What could not be carried over, for the exit code and whoever runs the script by hand.
$lost = @()
$passedOver = $false
function Add-Lost([string]$What) { $script:lost = @($script:lost) + $What }

# What the file of this name held that was renamed, to copy: nothing when it was empty, or is a link or cannot be read,
# which is a loss.
function Open-Aside([string]$Name, [string]$Path) {
    try {
        $content = [PlainFile]::OpenFinal($Path)
        if ($content -and $content.Length -gt 0) { return $content }
        if ($content) { $content.Dispose() }
    } catch {
        Write-Warning "Not copied: $_"
        Add-Lost $Name
    }
}

Add-Type -TypeDefinition $native
$Folder = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Folder).TrimEnd('\')
$data = New-Object DataFolder $Folder
if ($data.Reason) { Write-Warning "What was at $Folder was renamed, and a new folder made in its place: $($data.Reason)" }
# The whole folder was a link: what it led to is not looked for, and may have been an administrator's own arrangement.
if ($data.Reason -and -not $data.Aside) { Add-Lost 'what the link in the place of the folder led to' }
$contents = @{}
$candidates = @()
try {
    $kept = @()
    foreach ($name in $files.Keys) {
        $aside = $null
        if ($data.Keep($name, $files[$name], [ref]$aside)) { $kept += $name; continue }
        # A working file holds nothing worth keeping, except the lines waiting for the log.
        if ($name -like '*.lock') { continue }
        if (-not $aside -and $data.Aside) { $aside = $data.Aside + '\' + $name }
        if ($aside) { $contents[$name] = Open-Aside $name $aside } elseif ($data.WasLink) { Add-Lost $name }
    }
    # The name an administrator's "Save" writes first: nothing of the kind may be waiting for it.
    $data.PutAside('settings.properties.new')

    # A 0.1.0 user's settings and log, where this computer has none of its own yet. One that cannot be read is said, and
    # the files are made all the same.
    try {
        $empty = { param($name) -not $contents[$name] -and
            ($kept -notcontains $name -or (Get-Item -LiteralPath (Join-Path $Folder $name) -Force).Length -eq 0) }
        if (($AdoptFrom -or $AdoptFromProfiles) -and (& $empty 'settings.properties')) {
            $candidates = @(Find-Adopted)
            $adopted = $candidates | Sort-Object LastUse | Select-Object -Last 1
            if ($adopted) {
                $adoptedLog = & $empty 'openings.csv'
                if ($adopted.Log -and $adoptedLog) { $contents['openings.csv'] = $adopted.Log }
                $contents['settings.properties'] = $adopted.Settings
            } elseif ($passedOver) {
                Add-Lost "0.1.0's settings"
            }
        }
    } catch {
        Write-Warning "The 0.1.0 settings were not copied: $_"
        Add-Lost "0.1.0's settings"
    }

    # The log before the settings, as $files has them: settings that arrived without it would make the next install
    # skip it. A copy that fails leaves the file empty.
    foreach ($name in $files.Keys) {
        if ($contents[$name]) {
            try {
                if ($kept -contains $name) {
                    $data.RemoveEmpty($name)
                    $kept = @($kept -ne $name)
                }
                $data.Make($name, $files[$name], $contents[$name])
                continue
            } catch {
                Write-Warning "${name} was not copied: $_"
                Add-Lost $name
            }
        }
        if ($kept -notcontains $name) { $data.Make($name, $files[$name], $null) }
    }
} finally {
    foreach ($content in $contents.Values) { if ($content) { $content.Dispose() } }
    foreach ($candidate in $candidates) {
        $candidate.Settings.Dispose()
        if ($candidate.Log) { $candidate.Log.Dispose() }
    }
    $data.Dispose()
}
if ($lost) {
    Write-Warning "Not carried over: $($lost -join ', ')"
    exit 2
}
