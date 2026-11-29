"""Stage 0: can our own host bring the controller up?  Reset, vendor firmware load, identity, buffers.

Usage: python stage0.py [transport]      default: usb:[driver=rtk]0BDA:C820
"""
import asyncio, logging, sys

from bumble import hci
from bumble.company_ids import COMPANY_IDENTIFIERS
from bumble.host import Host
from bumble.transport import open_transport


async def main(spec):
    logging.basicConfig(level=logging.WARNING, format="%(name)s %(levelname)s %(message)s")
    logging.getLogger("bumble.drivers.rtk").setLevel(logging.INFO)
    async with await asyncio.wait_for(open_transport(spec), 20) as (source, sink):
        host = Host(source, sink)
        await asyncio.wait_for(host.reset(), 120)
        v = host.local_version
        print(f"RESET OK  hci_version={v.hci_version} hci_subversion={v.hci_subversion:#06x} lmp_subversion={v.lmp_subversion:#06x} "
              f"manufacturer={COMPANY_IDENTIFIERS.get(v.company_identifier, v.company_identifier)}")
        print("enhanced SCO setup command:", host.supports_command(hci.HCI_ENHANCED_SETUP_SYNCHRONOUS_CONNECTION_COMMAND),
              "| classic SCO setup command:", host.supports_command(hci.HCI_SETUP_SYNCHRONOUS_CONNECTION_COMMAND))
        print("ACL buffers:", host.hc_total_num_acl_data_packets, "x", host.hc_acl_data_packet_length, "bytes")


if __name__ == "__main__":
    try:
        asyncio.run(main(sys.argv[1] if len(sys.argv) > 1 else "usb:[driver=rtk]0BDA:C820"))
    except Exception as e:
        print("FAILED:", type(e).__name__, e)
        sys.exit(1)
