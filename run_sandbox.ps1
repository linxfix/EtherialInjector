$env:LOCALAPPDATA = "$env:TEMP\licsandbox"
New-Item -ItemType Directory -Force -Path $env:LOCALAPPDATA | Out-Null

& "C:\Users\Malin\OneDrive\Рабочий стол\EtherialInjector\build\EtherialInjector.exe"