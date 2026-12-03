const { init, setPlatformAPI, use } = require("echarts/core");
const { BarChart, CandlestickChart, LineChart, PieChart, RadarChart, ScatterChart } = require("echarts/charts");
const { GraphicComponent, GridComponent, LegendComponent, RadarComponent, TitleComponent } = require("echarts/components");
const { SVGRenderer } = require("echarts/renderers");

use([
    BarChart, CandlestickChart, LineChart, PieChart, RadarChart, ScatterChart,
    GraphicComponent, GridComponent, LegendComponent, RadarComponent, TitleComponent,
    SVGRenderer
]);

let metrics;
setPlatformAPI({
    measureText(text, font) {
        if (!metrics) metrics = new OffscreenCanvas(1, 1).getContext("2d");
        metrics.font = font;
        return metrics.measureText(text);
    }
});

const escape = value => String(value).replace(/&/g, "&amp;").replace(/</g, "&lt;")
    .replace(/>/g, "&gt;").replace(/"/g, "&quot;");

function xml({ tag, attrs, children, text }) {
    const attributes = Object.entries(attrs || {})
        .filter(([, value]) => value != null && value !== false)
        .map(([key, value]) => ' ' + key + '="' + escape(value) + '"').join("");
    const body = children ? children.map(xml).join("") : text == null ? "" : escape(text);
    return "<" + tag + attributes + ">" + body + "</" + tag + ">";
}

exports.render = (option, size) => {
    const chart = init(null, null, { renderer: "svg", ssr: true, width: size.w, height: size.h });
    try {
        chart.setOption({ ...option, animation: false });
        // The SVG writer in zrender leaves quotes in font-family attributes unescaped.
        const svg = chart.getZr().painter.renderToVNode({ useViewBox: true, compress: true });
        return xml(svg);
    } finally {
        chart.dispose();
    }
};
