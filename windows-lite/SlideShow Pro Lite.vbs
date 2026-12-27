Set WshShell = CreateObject("WScript.Shell")
Set FSO = CreateObject("Scripting.FileSystemObject")
base = FSO.GetParentFolderName(WScript.ScriptFullName)
WshShell.CurrentDirectory = base
WshShell.Run "pythonw.exe """ & base & "\slideshow_pro_lite.py""", 0, False
