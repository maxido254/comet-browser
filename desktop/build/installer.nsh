!macro customInstall
  WriteRegStr SHCTX "Software\Classes\CometHTML" "" "Comet web page"
  WriteRegStr SHCTX "Software\Classes\CometHTML\DefaultIcon" "" "$INSTDIR\${APP_EXECUTABLE_FILENAME},0"
  WriteRegStr SHCTX "Software\Classes\CometHTML\shell\open\command" "" '"$INSTDIR\${APP_EXECUTABLE_FILENAME}" "%1"'
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet" "" "Comet"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\DefaultIcon" "" "$INSTDIR\${APP_EXECUTABLE_FILENAME},0"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\shell\open\command" "" '"$INSTDIR\${APP_EXECUTABLE_FILENAME}"'
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities" "ApplicationName" "Comet"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities" "ApplicationDescription" "Comet web browser"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities\URLAssociations" "http" "CometHTML"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities\URLAssociations" "https" "CometHTML"
  WriteRegStr SHCTX "Software\RegisteredApplications" "Comet" "Software\Clients\StartMenuInternet\Comet\Capabilities"
!macroend

!macro customUnInstall
  DeleteRegKey SHCTX "Software\Classes\CometHTML"
  DeleteRegKey SHCTX "Software\Clients\StartMenuInternet\Comet"
  DeleteRegValue SHCTX "Software\RegisteredApplications" "Comet"
!macroend
