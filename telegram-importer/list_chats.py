from common import client

async def main():
    print("\nAVAILABLE TELEGRAM CHATS\n")
    async for dialog in c.iter_dialogs():
        print(f"{dialog.name} | id={dialog.id}")

c = client()
with c:
    c.loop.run_until_complete(main())
