-- Lunex Lua モジュール台帳 lunex:fs の前処理スクリプト（中核スケジューラの後に実行される）。
if fs then
	local native_fs = fs
	fs = setmetatable({}, { __index = native_fs })
	function fs.saveFile(path, data)
		local content = data
		if type(data) == "table" then
			content = system.toJson(data)
		elseif type(data) ~= "string" then
			content = tostring(data)
		end
		return native_fs.saveFile(path, content)
	end
	function fs.readAsync(path)
		local eventName = "fs_read_" .. tostring(tonumber(system.getTime()) or 0) .. "_" .. tostring(math.random(10000, 99999))
		local success = native_fs.readFileAsync(path, eventName)
		if not success then
			return nil, "Invalid path, file not found, or is a directory"
		end
		local responsePath, data, err = system.awaitEvent(eventName)
		return data, err
	end
end
