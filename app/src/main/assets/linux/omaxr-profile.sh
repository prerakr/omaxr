# omaxr: when a command that ran for 10 seconds or more finishes, mark its tab and chime, so you can
# look away while it runs. omaxr installs this file and puts it back on each start.
if [ -n "$BASH_VERSION" ] && [ -n "$OMAXR_TERMINAL" ]; then
  _omaxr_after() {
    if [ -n "$_omaxr_start" ]; then
      local took=$((SECONDS - _omaxr_start))
      unset _omaxr_start
      if [ "$took" -ge 10 ]; then
        # Claude Code has its own hooks; leaving it isn't news.
        case "$(HISTTIMEFORMAT= history 1)" in
          *claude*) ;;
          *) /root/.omaxr/notify finished "Finished after ${took}s" ;;
        esac
      fi
    fi
  }
  # PS0 is expanded just before each command runs: note the time there, without printing anything.
  # bash 5.3's ${ ...; } runs in this shell, so the time sticks; older bash keeps an arithmetic one.
  if [ "${BASH_VERSINFO[0]}${BASH_VERSINFO[1]}" -ge 53 ]; then
    PS0='${ _omaxr_start=$SECONDS; }'
  else
    PS0='${_omaxr_start:0:$((_omaxr_start=SECONDS,0))}'
  fi
  PROMPT_COMMAND+=('_omaxr_after')
fi
