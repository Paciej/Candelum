# Candelum Hub

Broker (Mosquitto with TLS and Dynamic Security) and the Candelum Manager service.

Install on a clean Debian-based machine (Debian, Ubuntu, Linux Mint, Raspberry Pi OS):

    git clone --branch <tag> https://github.com/Paciej/Candelum.git
    cd Candelum/hub
    sudo ./install.sh

Options: `--secure-only`, `--legacy-account PASSWORD`, `--force`, `--uninstall`, `--purge`.
After the installation run `sudo candelum-info` to see the hub address, CA fingerprint and the latest pairing code.
