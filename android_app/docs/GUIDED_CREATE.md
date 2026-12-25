# Guided activity creation

A generic request such as `我想新增一個活動` now starts a conversation instead of falling through to task lookup. The assistant asks for name, date, time, and location, then exposes the existing review/confirmation action. It accepts multiple explicit details in one reply. Time and location can be omitted explicitly; name and date remain required.

Natural create lead-ins such as `我想新增讀書會` use the same interview. Complete quick commands such as `新增明天下午3點讀書會` keep the fast draft path. A new `clarify` response kind renders a normal chat reply and a cancel action, without an incomplete confirmation card. Conversation state is stored per existing session; only explicit confirmation through the review page saves tasks.

Dates and times are parsed only from explicit user input. Locations given in response to the location question are treated as text, so a location like `7/11便利商店` does not replace the event date. Invalid dates and week-only ranges request clarification. Cancel discards pending input. Switching to query or delete leaves the pending interview; deletion still requires its existing confirmation.

This extends the existing offline, bounded command assistant; it introduces no cloud API or language model dependency.
