# Prints the environment a new session would get: a running process keeps the environment it started with, so the
# system and then user variables are re-read from the registry and laid over it, with Path joined from both as Windows does.
# Expandable values are read unexpanded and expanded against the environment being built, since .NET would expand them
# against this process's environment, which is the server's stale one.
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false
function Set-FromRegistry($key) {
    foreach ($expand in $false, $true) {
        foreach ($name in $key.GetValueNames()) {
            if (($key.GetValueKind($name) -eq 'ExpandString') -ne $expand) { continue }
            $value = $key.GetValue($name, $null, 'DoNotExpandEnvironmentNames')
            if ($expand) { $value = [Environment]::ExpandEnvironmentVariables($value) }
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
    }
}
$userKey = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment')
Set-FromRegistry ([Microsoft.Win32.Registry]::LocalMachine.OpenSubKey('SYSTEM\CurrentControlSet\Control\Session Manager\Environment'))
$machinePath = $env:Path
Set-FromRegistry $userKey
if ($userKey.GetValueNames() -contains 'Path') { $env:Path = $machinePath + ';' + $env:Path }
$vars = [Environment]::GetEnvironmentVariables('Process')
foreach ($name in $vars.Keys) { [Console]::Out.WriteLine($name + '=' + $vars[$name]) }
