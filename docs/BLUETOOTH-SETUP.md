# ScootKite Bluetooth without sign-in

Pair while parked. The vehicle link works independently of the account and cloud screens.

1. Choose **Connect via Bluetooth** on the welcome screen. Allow Nearby devices when Android asks.
2. Open the scooter’s phone pairing screen. Use **Pair via QR** in ScootKite, or **Scan nearby** and tap the scooter name. **Data only** opens the separate readings connection, which does not provide dash controls.
3. Confirm Android’s pairing request for your scooter. If **Pairing required** appears, tap **Pair scooter**. Leave **Vehicle link** on for reconnection.
4. Under **Calls and notifications**, allow calls and contacts and enable **Notification access** for **ScootKite vehicle link**. Allow notifications for the ongoing link if Android asks. Other app alerts are optional and show the app name only. WhatsApp and WhatsApp Business previews can include message text.
5. Wait for **Dash connected**. This indicates Android reported a successful Bluetooth identity transmission. Check the connected indicator on the scooter itself. The test call is optional.

## Checks with the scooter

| Check | Expected behaviour |
| --- | --- |
| Switch ignition off and back on | With Bluetooth and Vehicle link still enabled, the app resends identity, call state and media without a test call. |
| Receive a call from a saved contact | The dash shows the caller name when the dialer exposes their identity. Test answer and decline on separate calls. |
| Play a track in a media app | Check the title and artist, then try pause, resume, previous, next and both volume directions. The player must support each requested action. |
| Receive a new WhatsApp message | Check the sender and preview. Group summaries, duplicates and messages predating the connection should not be replayed. |
| Enable **Other app alerts** | A new clearable alert should show only its app name on dashboards supporting toasts. |
| Press the joystick | Check the last button shown under **Calls and notifications**. A received command and its result help distinguish Bluetooth delivery from phone permissions. |

## Troubleshooting

- **Dash setup incomplete** means the phone could not send the identity message. Retry with the scooter awake. If needed, use the pairing QR code from the scooter.
- For a missing caller name, check Phone, Contacts and Notification access. Some dialers hide names, numbers or call actions. ScootKite does not require call log access.
- If the link stops when the phone locks, check the phone’s background settings under **Pairing and dash settings**.
- For a bug report, note the phone model, Android version, scooter model, dashboard software version, the status text and the last joystick result. Leave out personal details, QR codes, pairing tokens and Bluetooth addresses.
