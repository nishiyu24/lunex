-- Lunex Lua モジュール台帳 lunex:http の前処理スクリプト（中核スケジューラの後に実行される）。
if http then
	local native_http = http
	http = setmetatable({}, { __index = native_http })
	function http.request(url, method, body, headers)
		local eventName = "http_response_" .. tostring(tonumber(system.getTime()) or 0) .. "_" .. tostring(math.random(10000, 99999))
		native_http.requestAsync(url, method, body, headers, eventName)
		local responseUrl, res = system.awaitEvent(eventName)
		return res
	end
	function http.websocket(url, headers)
		local eventName = "ws_response_" .. tostring(tonumber(system.getTime()) or 0) .. "_" .. tostring(math.random(10000, 99999))
		native_http.websocketAsync(url, headers, eventName)
		local responseUrl, wsObj, err = system.awaitEvent(eventName)
		if not wsObj then
			return false, err
		end

		local is_open = true
		wsObj.onMessage = nil
		wsObj.onClose = nil

		local function onCloseListener(evUrl, reason)
			if evUrl == url then
				is_open = false
				removeEventListener("websocket_closed", onCloseListener)
				if type(wsObj.onClose) == "string" and _G[wsObj.onClose] then
					_G[wsObj.onClose](reason)
				elseif type(wsObj.onClose) == "function" then
					wsObj.onClose(reason)
				end
			end
		end
		addEventListener("websocket_closed", onCloseListener)

		local function onMessageListener(evUrl, msg)
			if evUrl == url then
				if type(wsObj.onMessage) == "string" and _G[wsObj.onMessage] then
					_G[wsObj.onMessage](msg)
				elseif type(wsObj.onMessage) == "function" then
					wsObj.onMessage(msg)
				end
			end
		end
		addEventListener("websocket_message", onMessageListener)

		local native_send = wsObj.send
		wsObj.send = function(msg)
			if not is_open then
				error("Attempt to send to closed WebSocket")
			end
			native_send(msg)
		end
		local native_close = wsObj.close
		wsObj.close = function()
			if is_open then
				is_open = false
				removeEventListener("websocket_closed", onCloseListener)
				removeEventListener("websocket_message", onMessageListener)
				native_close()
			end
		end
		return wsObj
	end
end
