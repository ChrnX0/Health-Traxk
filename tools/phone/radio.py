"""Puts the simulated band (BandOutside.kt) on the Bluetooth of an emulator, where the phone finds it, pairs and opens its serial line.

    python3 -u radio.py KEYS.json [AIR]

AIR is a transport of Bumble's: with nothing there it is the radio that the emulators of this computer share (netsim). On port 9544 it gives
the band what the phone sends, and on 9546 it takes orders, one a line: state, away (out of reach) and back. Needs `bumble[android]`.
"""
import asyncio
import sys
import time

from bumble.core import UUID
from bumble.device import Device, DeviceConfiguration
from bumble.rfcomm import Server, make_service_sdp_records
from bumble.transport import android_netsim, open_transport

SERIAL = UUID("00001101-0000-1000-8000-00805F9B34FB")
NAME = "Xiaomi Smart Band 10 BB01"
BAND, ORDERS = 9544, 9546
# Always the same one, as that of a band: with another the phone would have to pair again each time this begins.
ADDRESS = "D4:F0:EA:10:BB:01"
CHANNEL = 0x00010001


def say(*what):
    print(time.strftime("%H:%M:%S"), *what, flush=True)


class Radio:
    def __init__(self, device):
        self.device = device
        self.phones = []
        self.lines = 0
        # The pieces that went each way: each of them wakes both ends.
        self.heard = self.said = 0

    def found(self, phone):
        say("the phone is here", phone.peer_address)
        self.phones.append(phone)

        def gone(reason):
            say("the phone is gone, reason", reason)
            self.phones.remove(phone)

        phone.on("disconnection", gone)
        phone.on("pairing", lambda *_: say("paired"))
        phone.on("pairing_failure", lambda *why: say("not paired:", *why))

    async def line(self, serial):
        """From when the phone opens the serial line until one of the two closes it."""
        say("the line is open")
        self.lines += 1
        try:
            reader, writer = await asyncio.open_connection("127.0.0.1", BAND)

            def heard(piece):
                self.heard += 1
                writer.write(piece)

            serial.sink = heard
            serial.on(serial.EVENT_CLOSE, writer.close)
            while said := await reader.read(4096):
                self.said += 1
                serial.write(said)
                await serial.drain()
        except OSError as error:
            say("the band is gone:", repr(error))
        self.lines -= 1
        say("the line is closed")

    async def order(self, what):
        if what in ("away", "back"):
            await self.device.set_connectable(what == "back")
            await self.device.set_discoverable(what == "back")
            for phone in list(self.phones) if what == "away" else []:
                await phone.disconnect()
        elif what != "state":
            return f"no such order: {what}"
        return f"{len(self.phones)} phones, {self.lines} lines, {self.heard} heard, {self.said} said"

    async def obey(self, reader, writer):
        while asked := await reader.readline():
            writer.write((await self.order(asked.decode().strip()) + "\n").encode())
            await writer.drain()
        writer.close()


async def main():
    keys, air = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "android-netsim:name=band"
    chip = android_netsim.Chip
    android_netsim.Chip = lambda **given: chip(address=ADDRESS, **given)
    async with await open_transport(air) as hci:
        device = Device.from_config_with_hci(
            DeviceConfiguration(name=NAME, class_of_device=0x000704, classic_enabled=True, keystore=f"JsonKeyStore:{keys}"), hci.source, hci.sink,
        )
        radio = Radio(device)
        channel = Server(device).listen(lambda serial: asyncio.create_task(radio.line(serial)))
        device.sdp_service_records = {CHANNEL: make_service_sdp_records(CHANNEL, channel, SERIAL)}
        device.on("connection", radio.found)
        await device.power_on()
        await device.set_discoverable(True)
        await device.set_connectable(True)
        say("on the air:", NAME, device.public_address, "channel", channel)
        async with await asyncio.start_server(radio.obey, "127.0.0.1", ORDERS):
            await hci.source.wait_for_termination()


asyncio.run(main())
