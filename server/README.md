# The hub on a home server

Not tried on a real server yet. The hub needs Java 17 or later. It must be the only hub that runs the household, so follow "Move from the tablet" in order.

## Linux (Debian or Ubuntu)

Build with `gradle :hub:installDist`, copy `hub/build/install/hub/` and `web/` to the server, then:

    sudo apt install openjdk-21-jre-headless
    sudo useradd --system --home-dir /var/lib/household --shell /usr/sbin/nologin household
    sudo mkdir -p /opt/household && sudo cp -r bin lib web /opt/household/
    sudo install -d -o household -g household -m 700 /etc/household
    sudo -u household sh -c 'umask 077; head -c 32 /dev/urandom > /etc/household/key'
    sudo cp household.service /etc/systemd/system/
    sudo systemctl daemon-reload && sudo systemctl enable --now household

Routines use the server's clock, so set its time zone: `sudo timedatectl set-timezone <your time zone, such as America/Denver>`.

## Mac mini

The same program runs on a Mac with Java 17 or later (`hub server <data> <web> 8420 <key file>`). Two things differ. Tailscale and the Household Mac app only run while someone is signed in to the Mac, so it has to be signed in again after a restart. With FileVault on, that takes a person after every power cut. There is no launchd file yet.

## Open it to the household's devices

    sudo tailscale up --advertise-tags=tag:home-server     # after the tag is in the access rules
    sudo tailscale serve --bg 8420
    tailscale serve status                                 # must not say Funnel

The server's name and the tailnet's name end up in a public list of certificates, so give the server a plain name. Never turn on Funnel. The hub refuses it.

Devices with a tag cannot open the hub, because Serve does not name a user for them. Leave the tablet, phones and laptops untagged.

## Connect

    sudo -u household /opt/household/bin/hub icloud /var/lib/household/data /etc/household/key
    sudo systemctl restart household
    sudo -u household /opt/household/bin/hub code /var/lib/household/data

## Move from the tablet

1. On the tablet: Settings, Screens and backup, Backup. Save the file.
2. Stop the tablet's hub from running the household. This needs a tablet version that does not exist yet.
3. Pair a browser with the server, then restore the file on its Devices page.
4. Connect iCloud, the Mac app and the lights again. Set up routines again. None of these are in the backup.

## Back up

Copy `/var/lib/household/data` every night to an encrypted backup in another place. It leaves out the key file on purpose: whoever restores it types the iCloud password and adds the light keys again.
