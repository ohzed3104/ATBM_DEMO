const token = location.hash.slice(1);
const statusText = document.querySelector("#status");
const nameText = document.querySelector("#name");
const sizeText = document.querySelector("#size");
const download = document.querySelector("#download");

async function redeem(action) {
    const response = await fetch("/api/shared/" + action, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ token }),
        cache: "no-store",
        credentials: "omit",
        referrerPolicy: "no-referrer"
    });
    if (response.status === 429) throw new Error("Quá nhiều yêu cầu. Hãy thử lại sau.");
    if (!response.ok) throw new Error("Liên kết hoặc quyền truy cập không còn hiệu lực.");
    return response;
}

async function displayDocument() {
    try {
        if (!/^[A-Za-z0-9_-]{43}$/.test(token)) throw new Error("Liên kết không hợp lệ.");
        const response = await redeem("detail");
        const documentInfo = await response.json();
        nameText.textContent = documentInfo.name;
        sizeText.textContent = documentInfo.size.toLocaleString("vi-VN") + " byte";
        nameText.hidden = false;
        sizeText.hidden = false;
        statusText.textContent = documentInfo.permission === "DOWNLOAD" ? "" : "Bạn có quyền xem thông tin tài liệu.";
        download.hidden = documentInfo.permission !== "DOWNLOAD";
        download.addEventListener("click", async () => {
            download.disabled = true;
            try {
                const response = await redeem("content");
                const url = URL.createObjectURL(await response.blob());
                const anchor = document.createElement("a");
                anchor.href = url;
                anchor.download = documentInfo.name;
                anchor.click();
                setTimeout(() => URL.revokeObjectURL(url), 1000);
                statusText.textContent = "";
            } catch (error) {
                statusText.textContent = error.message;
            } finally {
                download.disabled = false;
            }
        });
    } catch (error) {
        statusText.textContent = error.message;
    }
}
displayDocument();
