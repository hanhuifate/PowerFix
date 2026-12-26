"""Offline loopback integration with the official Python MCP client. No phone or credentials needed."""
import asyncio
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import httpx
from mcp import ClientSession
from mcp.client.streamable_http import streamablehttp_client


async def run():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        port=sock.getsockname()[1]
    base=f"http://127.0.0.1:{port}"
    a,b=secrets.token_urlsafe(32),secrets.token_urlsafe(32)
    env=dict(os.environ,MCP_KEY=a,PHONE_KEY=b,PORT=str(port),NO_PROXY="127.0.0.1")
    child=subprocess.Popen(["node",str(Path(__file__).with_name("relay.mjs"))],env=env,
                           stdout=subprocess.PIPE,creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
    try:
        assert b"ready" in child.stdout.readline()
        async with streamablehttp_client(base+"/mcp/"+a) as (read,write,_):
            async with ClientSession(read,write) as client:
                info=await client.initialize()
                print(info.serverInfo.name,info.protocolVersion)
                tools=(await client.list_tools()).tools
                assert len(tools)==27
                print([t.name for t in tools])
                async with httpx.AsyncClient(trust_env=False,headers={"Authorization":"Bearer "+b}) as phone:
                    poll=asyncio.create_task(phone.post(base+"/device/poll",json={}))
                    await asyncio.sleep(.25)
                    command=asyncio.create_task(client.call_tool("phone_screen",{}))
                    received=(await poll).json()
                    assert received["name"]=="phone_screen"
                    fixture={"nodes":[{"id":1,"label":"Test only","click":True}]}
                    res=await phone.post(base+"/device/reply",json={"id":received["id"],"result":fixture})
                    assert res.status_code==200
                    reply=await command
                    assert not reply.isError and json.loads(reply.content[0].text)==fixture
                    print("MCP client + synthetic phone reply: OK")
    finally:
        child.terminate()
        child.wait(5)

if __name__=="__main__":
    asyncio.run(run())
