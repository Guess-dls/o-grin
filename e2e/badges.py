"""Real-message regression. Requires two temporary, authorized app sessions.

Save the recipient's Playwright storage_state under /tmp/browser, then authorize
the sender with lovable auth-session before running this file. No credentials
are embedded or printed. Native OS icon rendering requires physical devices.
"""
import argparse
import asyncio
from pathlib import Path
from playwright.async_api import async_playwright
from lovable_playwright_defaults import signed_in_context


async def rpc(page, name, data=None):
    return await page.evaluate("""async ({name,data}) => {
      const {supabase}=await import('/src/integrations/supabase/client.ts');
      const result=await supabase.rpc(name,data||{});
      if(result.error) throw new Error(result.error.message);
      return result.data;
    }""", {"name": name, "data": data})


async def total(page):
    return (await rpc(page, "notification_badge_snapshot"))["total"]


async def verify(recipient_session):
    shots = Path("/tmp/browser/badge-e2e")
    shots.mkdir(parents=True, exist_ok=True)
    async with async_playwright() as p:
        browser = await p.chromium.launch(headless=True)
        sender = await signed_in_context(browser)
        recipient = await browser.new_context(storage_state=recipient_session)
        await recipient.add_init_script("""if(location.origin==='http://localhost:8080') {
          window.badgeCalls=[];
          navigator.setAppBadge=async(n)=>window.badgeCalls.push(n);
          navigator.clearAppBadge=async()=>window.badgeCalls.push(0);
        }""")
        receiving = await recipient.new_page()
        sending = await sender.new_page()
        await receiving.goto("http://localhost:8080/chats", wait_until="networkidle")
        await sending.goto("http://localhost:8080/chats", wait_until="networkidle")
        initial = await rpc(receiving, "notification_badge_snapshot")
        base = initial["total"]
        conversation = await rpc(sending, "start_direct_conversation", {"_other": initial["userId"]})
        await sending.goto("http://localhost:8080/chat/" + conversation, wait_until="networkidle")
        # Clean only this test conversation's read state before assertions.
        await rpc(receiving, "mark_notifications_read", {"_conversation": conversation})
        base = await total(receiving)
        for content in ["Test badge A", "Test badge B"]:
            await sending.get_by_placeholder("Message", exact=True).fill(content)
            await sending.get_by_role("button", name="Envoyer", exact=True).click()
            await sending.get_by_text(content, exact=True).last.wait_for()
        await receiving.wait_for_function("n=>window.badgeCalls.at(-1)===n", arg=base + 2)
        assert await total(receiving) == base + 2, "Two received messages must count as two"
        await receiving.screenshot(path=str(shots / "received.png"))

        message = await sending.evaluate("""async (conversation) => {
          const {supabase}=await import('/src/integrations/supabase/client.ts');
          const result=await supabase.from('messages').select('id')
            .eq('conversation_id',conversation).eq('body','Test badge B')
            .is('deleted_at',null).order('created_at',{ascending:false}).limit(1).single();
          if(result.error) throw new Error(result.error.message);
          return result.data.id;
        }""", conversation)
        await rpc(sending, "delete_message_for_everyone", {"_msg": message})
        await receiving.wait_for_function("n=>window.badgeCalls.at(-1)===n", arg=base + 1)
        assert await total(receiving) == base + 1, "Deletion must remove exactly one unread message"

        await receiving.goto("http://localhost:8080/chat/" + conversation, wait_until="networkidle")
        await receiving.wait_for_function("n=>window.badgeCalls.at(-1)===n", arg=base)
        assert await total(receiving) == base, "Reading must clear only this conversation"
        await receiving.get_by_role("button", name="Paramètres de la conversation").click()
        await receiving.get_by_role("button", name="Marquer comme non lu", exact=True).click()
        await receiving.wait_for_url("**/chats")
        await receiving.wait_for_function("n=>window.badgeCalls.at(-1)===n", arg=base + 1)
        assert await total(receiving) == base + 1, "Mark unread must restore one received message"

        second_session = await recipient.new_page()
        await second_session.goto("http://localhost:8080/chat/" + conversation, wait_until="networkidle")
        await receiving.wait_for_function("n=>window.badgeCalls.at(-1)===n", arg=base)
        assert await total(receiving) == base, "Read changes must reach another session in real time"
        await second_session.close()
        await receiving.evaluate("""async()=>{
          const {supabase}=await import('/src/integrations/supabase/client.ts');
          await supabase.auth.signOut();
        }""")
        await receiving.wait_for_url("**/auth")
        await receiving.wait_for_function("window.badgeCalls.at(-1)===0")
        print("Real-message badge regression passed: receive, delete, read, unread, other session, logout.")
        await browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--recipient-session", required=True)
    args = parser.parse_args()
    session = Path(args.recipient_session).resolve()
    if not session.is_relative_to(Path("/tmp/browser")):
        parser.error("Keep temporary session files under /tmp/browser.")
    asyncio.run(verify(str(session)))